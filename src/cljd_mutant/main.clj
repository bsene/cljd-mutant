(ns cljd-mutant.main
  "Mutates a copy of a ClojureDart project, one form at a time, and runs its tests on each mutant."
  (:require [cljd-mutant.mutate :refer [mutants]]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.java.shell :refer [sh]]
            [clojure.string :as str])
  (:import (java.io File)
           (java.nio.file CopyOption FileVisitOption Files LinkOption Path StandardCopyOption)
           (java.nio.file.attribute FileAttribute)
           (java.util.concurrent LinkedBlockingQueue TimeUnit)))

(def ^:private windows? (str/starts-with? (str/lower-case (System/getProperty "os.name" "")) "windows"))

(defn- fail! [& msg] (throw (ex-info (apply str msg) {::expected true})))

(defn- command
  "The command line to run. On Windows the Clojure CLI, Dart and Flutter are batch files, so they need cmd.exe."
  [windows? & cmd]
  (if (and windows? (#{"clojure" "dart" "flutter"} (first cmd)))
    (vec (concat ["cmd.exe" "/c"] cmd))
    (vec cmd)))

(defn- start ^Process [dir & cmd]
  (.start (doto (ProcessBuilder. ^java.util.List (apply command windows? cmd))
            (.directory dir)
            (.redirectErrorStream true))))

(defn- terminate! [^java.lang.ProcessHandle h]
  (.destroyForcibly h)
  (try (.get (.onExit h) 5 TimeUnit/SECONDS) (catch Exception _ nil)))

(defn- kill! [^Process p]
  (let [children (vec (iterator-seq (.iterator (.descendants p))))]
    (run! terminate! (concat (reverse children) [(.toHandle p)]))))

;; ---------- project ----------

(defn- project [dir]
  (let [f (io/file dir "deps.edn")
        {:keys [paths deps] opts :cljd/opts} (if (.exists f) (edn/read-string (slurp f :encoding "UTF-8")) (fail! "No deps.edn in " dir))]
    (when-not (:kind opts) (fail! "deps.edn has no :cljd/opts :kind"))
    ;; ponytail: relative :local/root breaks once the project is copied; rewrite deps.edn if someone needs it
    (when-let [r (some #(when-not (.isAbsolute (io/file %)) %) (keep :local/root (vals deps)))]
      (fail! "Relative :local/root is not supported: " r))
    {:paths paths :kind (name (:kind opts))}))

(defn- ensure-dirs! [^Path p] (Files/createDirectories p (make-array FileAttribute 0)))

(defn- excluded?
  "Is this path one the copy leaves out: /build at the root, .git and .cpcache anywhere?"
  [^Path rel]
  (let [parts (map str rel)]
    (or (= "build" (first parts)) (some #{".git" ".cpcache"} parts))))

(defn- copy!
  "Copies dir to to without calling rsync, so it runs on Windows too. A link into the project becomes a
  link into the copy, so nothing leads back to the original. A link out of it is replaced by what it
  points to, and a dangling one is skipped."
  [dir to]
  (let [follow (make-array LinkOption 0)
        root (.toRealPath (.toPath (io/file dir)) follow)
        dest (.toPath (io/file to))]
    (letfn [(relink! [^Path real ^Path target]
              (when (and (.startsWith real root) (not (excluded? (.relativize root real))))
                (let [rel (.relativize (.getParent target) (.resolve dest (.relativize root real)))]
                  (try
                    (Files/createSymbolicLink target (.resolve (.toPath (io/file ".")) rel) (make-array FileAttribute 0))
                    (catch java.io.IOException _ nil) ; Windows may refuse links, so copy the content
                    (catch UnsupportedOperationException _ nil)))))
            (walk! [^Path p ^Path target parents]
              (when (and (not (excluded? (.relativize dest target))) (Files/exists p follow))
                (let [real (.toRealPath p follow)]
                  (cond
                    (and (Files/isSymbolicLink p) (relink! real target)) nil
                    (Files/isDirectory p follow)
                    (when-not (parents real) ; a folder that contains itself through a link
                      (ensure-dirs! target)
                      (doseq [^Path child (with-open [s (Files/newDirectoryStream p)] (vec s))]
                        (walk! child (.resolve target (.getFileName child)) (conj parents real))))
                    :else
                    (Files/copy p target (into-array CopyOption [StandardCopyOption/REPLACE_EXISTING]))))))]
      (try
        (walk! root dest #{})
        (catch java.io.IOException e (fail! "Copy failed: " (.getMessage e)))))))

(defn- delete-tree! [^File dir]
  (let [root (.toPath dir)]
    (when (Files/exists root (make-array LinkOption 0))
      (let [paths (with-open [s (Files/walk root (make-array FileVisitOption 0))]
                    (vec (sort-by #(.getNameCount ^Path %) (fn [a b] (compare b a)) (iterator-seq (.iterator s)))))]
        (doseq [^Path p paths]
          (try (Files/deleteIfExists p)
               (catch java.io.IOException _ ; read-only files on Windows
                 (.setWritable (.toFile p) true)
                 (Files/deleteIfExists p))))))))

(defn- real-path
  "The real path, following links. Uses NIO because getCanonicalPath does not resolve links on Windows."
  ^Path [^File f]
  (.toRealPath (.toPath f) (make-array LinkOption 0)))

(defn- files-under
  "Like file-seq, without the folders and dangling links, and it does not re-enter a folder that contains
  itself through a link."
  [^File f parents]
  (if (.isDirectory f)
    (let [real (str (real-path f))]
      (when-not (parents real) (mapcat #(files-under % (conj parents real)) (.listFiles f))))
    (when (.exists f) [f])))

(defn- sources
  "The source files under paths. A file also reachable through a link is listed once, under its own path."
  [dir paths]
  (let [root (real-path (io/file dir))
        found (for [p paths, ^File f (files-under (.toFile (.resolve root p)) #{}) :when (re-find #"\.clj[cd]$" (.getName f))] f)
        abs (fn [^File f] (.normalize (.toAbsolutePath (.toPath f))))
        own? (fn [^File f] (= (abs f) (real-path f)))
        own (set (map real-path (filter own? found)))]
    (for [^File f found :when (or (own? f) (not (own (real-path f))))]
      ;; forward slashes everywhere, so git, reports and the copied path agree on Windows too
      (str/replace (str (.relativize root (abs f))) (str File/separator) "/"))))

(defn- ns->file [files n]
  (let [suffix (str "/" (-> n (str/replace "." "/") (str/replace "-" "_")))]
    (or (some #(when (str/ends-with? (str/replace % #"\.clj[cd]$" "") suffix) %) files)
        (fail! "No source file for namespace " n))))

(defn- test-file? [f] (str/includes? (slurp f :encoding "UTF-8") "cljd.test"))

;; ---------- changed lines ----------

(defn- git [dir & args]
  (let [{:keys [exit out err]} (apply sh "git" (concat args [:dir dir]))]
    (if (zero? exit) out (fail! "--since failed, git says: " (str/trim err)))))

(defn changed-since
  "A predicate for the mutants of file that touch a line changed since dir's branch left ref.
  Uncommitted changes count, and so does every line of an untracked file."
  [dir ref file]
  (let [diff (git dir "diff" "--merge-base" "--unified=0" "--no-color" "--no-ext-diff" "--no-textconv" ref "--" file)
        hunks (for [[_ start n] (re-seq #"(?m)^@@ -\S+ \+(\d+)(?:,(\d+))? @@" diff)
                    :let [start (parse-long start)]]
                [start (+ start (if n (parse-long n) 1))])
        untracked? (str/blank? (git dir "ls-files" "--" file))]
    (fn [{:keys [line before]}]
      (let [end (+ line (count (filter #{\newline} before)))]
        (or untracked? (boolean (some (fn [[from to]] (and (< from to) (< line to) (<= from end))) hunks)))))))

;; ---------- compiler ----------

(defn- start-compiler [dir test-nses]
  (let [q (LinkedBlockingQueue.)
        p (apply start dir "clojure" "-M:cljd" "watch" test-nses)]
    (future (with-open [r (io/reader (.getInputStream p))] (run! #(.put q %) (line-seq r)))
            (.put q ::exit))
    {:process p :lines q}))

(defn- compiled?
  "Waits for the watcher's next verdict. Throws rather than guess when there is none."
  [{:keys [^LinkedBlockingQueue lines]} secs]
  (loop [seen []]
    (let [l (.poll lines secs TimeUnit/SECONDS)]
      (cond (or (nil? l) (= ::exit l)) (fail! "The ClojureDart compiler gave no result:\n" (str/join "\n" (take-last 20 seen)))
            (str/includes? l "Compilation succeeded") true
            (str/includes? l "Compilation error") false
            :else (recur (conj seen l))))))

(defn- move-replacing! [^File from ^File to]
  (try
    (Files/move (.toPath from) (.toPath to)
                (into-array CopyOption [StandardCopyOption/ATOMIC_MOVE StandardCopyOption/REPLACE_EXISTING]))
    (catch java.io.IOException _
      (Files/move (.toPath from) (.toPath to)
                  (into-array CopyOption [StandardCopyOption/REPLACE_EXISTING])))))

(defn- write-and-compile! [compiler dir file text]
  (.clear ^LinkedBlockingQueue (:lines compiler))
  (let [tmp (io/file dir ".cljd-mutant.tmp")] ; moved into place so the watcher never reads half a file
    (spit tmp text :encoding "UTF-8")
    (move-replacing! tmp (io/file dir file)))
  (compiled? compiler 60))

;; ---------- tests ----------

(defn- run-tests [dir kind secs]
  (let [p (apply start dir kind "test" (when (= "flutter" kind) ["--fail-fast"]))
        out (future (slurp (.getInputStream p)))]
    (if (.waitFor p secs TimeUnit/SECONDS)
      {:out @out
       :status (cond (zero? (.exitValue p)) :survived
                     (re-find #"Compilation failed|Failed to load" @out) :invalid
                     :else :killed)}
      (do (kill! p) {:status :timeout :out "timed out"}))))

;; ---------- report ----------

(defn score [results]
  (let [{:keys [killed timeout survived] :or {killed 0 timeout 0 survived 0}} (frequencies (map :status results))
        detected (+ killed timeout)]
    (when (pos? (+ detected survived)) (* 100.0 (/ detected (+ detected survived))))))

(defn- one-line [s] (let [s (str/replace s #"\s+" " ")] (if (> (count s) 60) (str (subs s 0 57) "...") s)))

(defn- describe [{:keys [file line col before after]}]
  (str file ":" line ":" col "  " (one-line before) "  ->  " (one-line after)))

(defn- report [results]
  (doseq [[status title] [[:survived "Survived"] [:invalid "Did not compile (not scored)"]]
          :let [rs (filter #(= status (:status %)) results)] :when (seq rs)]
    (println (str "\n" title ":"))
    (run! #(println " " (describe %)) rs))
  (println "\n" (frequencies (map :status results)))
  (println (if-some [s (score results)] (format "Mutation score: %.1f%%" s) "Nothing was scored.")))

;; ---------- run ----------

(defn split
  "Cuts todo into at most n runs of neighbours, so each copy works on few files."
  [n todo]
  ;; ponytail: fixed shares, a copy can finish early; use a shared queue if they prove uneven
  (partition-all (max 1 (quot (+ (count todo) (dec n)) n)) todo))

(defn in-parallel
  "Calls (f stopped x) for every x at once. After a failure, stopped turns true, the others are left to
  finish, and the failure is thrown."
  [f xs]
  (let [stopped (atom false)
        workers (mapv #(future (try {:ok (f stopped %)} (catch Throwable t (reset! stopped true) {:error t}))) xs)
        results (mapv deref workers)]
    (some->> results (keep :error) first throw)
    (mapv :ok results)))

(defn- say [& words] (locking *out* (println (str/join " " words))))

(defn- test-all [dir {:keys [paths kind]} secs stopped todo]
  (let [tests (for [f (sources dir paths) :when (test-file? (io/file dir f))]
                (second (re-find #"\(ns\s+(?:\^\S+\s+)*([^\s)]+)" (slurp (io/file dir f) :encoding "UTF-8"))))
        main (str (get-in (edn/read-string (slurp (io/file dir "deps.edn") :encoding "UTF-8")) [:cljd/opts :main]))
        compiler (start-compiler dir (distinct (cons main tests)))]
    (try
      (when-not (compiled? compiler 300) (fail! "The project does not compile."))
      (let [{:keys [status out]} (run-tests dir kind secs)]
        (when (not= :survived status) (fail! "The tests must pass before mutating, and they did not:\n" out)))
      (doall
       (for [[file ms] (group-by :file todo)
             :let [original (slurp (io/file dir file) :encoding "UTF-8")]
             m (concat ms [::restore])
             :while (not @stopped)
             :let [ok (write-and-compile! compiler dir file (if (= ::restore m) original (:text m)))]
             :when (or (not= ::restore m) (and (not ok) (fail! "Could not restore " file)))]
         (let [r (assoc m :status (if ok (:status (run-tests dir kind secs)) :invalid))]
           (say (format "%-9s" (name (:status r))) (describe r))
           r)))
      (finally (kill! (:process compiler))))))

(defn parse-args [args]
  (loop [[a & more] args, opts {:nses [] :min 0.0 :timeout 120 :jobs 1.0}]
    (case a
      nil (if (< (:jobs opts) 1) (fail! "--jobs needs at least 1") opts)
      "--dry-run" (recur more (assoc opts :dry-run true))
      ("--min" "--sample" "--timeout" "--jobs")
      (recur (rest more) (assoc opts (keyword (subs a 2)) (or (some-> (first more) parse-double) (fail! a " needs a number"))))
      "--since" (recur (rest more) (assoc opts :since (let [r (first more)]
                                                        (if (or (nil? r) (str/starts-with? r "-")) (fail! a " needs a branch or commit") r))))
      (if (str/starts-with? a "-") (fail! "Unknown option " a) (recur more (update opts :nses conj a))))))

(defn- run [args]
  (let [{:keys [nses dry-run sample since timeout jobs] minimum :min} (parse-args args)
        dir (.getCanonicalFile (io/file "."))
        {:keys [paths] :as proj} (project dir)
        files (sources dir paths)
        targets (if (seq nses) (map #(ns->file files %) nses) (remove #(test-file? (io/file dir %)) files))
        found (vec (for [f targets
                         :let [changed? (if since (changed-since dir since f) any?)]
                         m (mutants (slurp (io/file dir f) :encoding "UTF-8")) :when (changed? m)]
                     (assoc m :file f)))
        todo (if sample (sort-by (juxt :file :line :col) (take (long sample) (shuffle found))) found)]
    (println (count found) "mutants," (count todo) "selected")
    (cond
      (and since (empty? found)) 0 ; a branch that changes no code must not fail CI
      (empty? todo) 2
      dry-run (do (run! #(println " " (describe %)) todo) 0)
      :else
      (let [tmp (.toFile (Files/createTempDirectory "cljd-mutant" (make-array java.nio.file.attribute.FileAttribute 0)))
            shares (split (long jobs) todo)
            clean! #(do (run! terminate! (vec (iterator-seq (.iterator (.descendants (java.lang.ProcessHandle/current))))))
                        (delete-tree! tmp))]
        (.addShutdownHook (Runtime/getRuntime) (Thread. ^Runnable clean!)) ; Ctrl-C
        (try
          (println "Compiling and running the unmutated tests in" (count shares) (if (next shares) "copies..." "copy..."))
          (let [results (apply concat (in-parallel
                                       (fn [stopped [i share]]
                                         (let [copy (io/file tmp (str i))]
                                           (copy! dir copy)
                                           (test-all copy proj (long timeout) stopped share)))
                                       (map-indexed vector shares)))
                s (score results)]
            (report results)
            (cond (nil? s) 2 (< s minimum) 1 :else 0))
          (finally (clean!)))))))

(defn -main [& args]
  (System/exit
   (try (run args)
        (catch clojure.lang.ExceptionInfo e
          (if (::expected (ex-data e)) (do (binding [*out* *err*] (println (ex-message e))) 2) (throw e))))))
