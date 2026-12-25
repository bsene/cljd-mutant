(ns cljd-mutant.main
  "Mutates a copy of a ClojureDart project, one form at a time, and runs its tests on each mutant."
  (:require [cljd-mutant.mutate :refer [mutants]]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.java.shell :refer [sh]]
            [clojure.string :as str])
  (:import (java.io File)
           (java.nio.file CopyOption Files StandardCopyOption)
           (java.util.concurrent LinkedBlockingQueue TimeUnit)))

(defn- fail! [& msg] (throw (ex-info (apply str msg) {::expected true})))

(defn- start ^Process [dir & cmd]
  (.start (doto (ProcessBuilder. ^java.util.List cmd) (.directory dir) (.redirectErrorStream true))))

(defn- kill! [^Process p]
  (let [family (cons (.toHandle p) (iterator-seq (.iterator (.descendants p))))]
    (run! #(.destroyForcibly ^java.lang.ProcessHandle %) family)))

;; ---------- project ----------

(defn- project [dir]
  (let [f (io/file dir "deps.edn")
        {:keys [paths deps] opts :cljd/opts} (if (.exists f) (edn/read-string (slurp f)) (fail! "No deps.edn in " dir))]
    (when-not (:kind opts) (fail! "deps.edn has no :cljd/opts :kind"))
    ;; ponytail: relative :local/root breaks once the project is copied; rewrite deps.edn if someone needs it
    (when-let [r (some #(when-not (.isAbsolute (io/file %)) %) (keep :local/root (vals deps)))]
      (fail! "Relative :local/root is not supported: " r))
    {:paths paths :kind (name (:kind opts))}))

(defn- copy! [dir to]
  (let [{:keys [exit err]} (sh "rsync" "-a" "--exclude" "/build" "--exclude" ".git" "--exclude" ".cpcache" (str dir "/") (str to "/"))]
    (when-not (zero? exit) (fail! "Copy failed: " err))))

(defn- sources [dir paths]
  (for [p paths, ^File f (file-seq (io/file dir p)) :when (re-find #"\.clj[cd]$" (.getName f))]
    (str (.relativize (.toPath (io/file dir)) (.toPath f)))))

(defn- ns->file [files n]
  (let [suffix (str "/" (-> n (str/replace "." "/") (str/replace "-" "_")))]
    (or (some #(when (str/ends-with? (str/replace % #"\.clj[cd]$" "") suffix) %) files)
        (fail! "No source file for namespace " n))))

(defn- test-file? [f] (str/includes? (slurp f) "cljd.test"))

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

(defn- write-and-compile! [compiler dir file text]
  (.clear ^LinkedBlockingQueue (:lines compiler))
  (let [tmp (io/file dir ".cljd-mutant.tmp")] ; moved into place so the watcher never reads half a file
    (spit tmp text)
    (Files/move (.toPath tmp) (.toPath (io/file dir file))
                (into-array CopyOption [StandardCopyOption/ATOMIC_MOVE StandardCopyOption/REPLACE_EXISTING])))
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
                (second (re-find #"\(ns\s+(?:\^\S+\s+)*([^\s)]+)" (slurp (io/file dir f)))))
        main (str (get-in (edn/read-string (slurp (io/file dir "deps.edn"))) [:cljd/opts :main]))
        compiler (start-compiler dir (distinct (cons main tests)))]
    (try
      (when-not (compiled? compiler 300) (fail! "The project does not compile."))
      (let [{:keys [status out]} (run-tests dir kind secs)]
        (when (not= :survived status) (fail! "The tests must pass before mutating, and they did not:\n" out)))
      (doall
       (for [[file ms] (group-by :file todo)
             :let [original (slurp (io/file dir file))]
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
                         m (mutants (slurp (io/file dir f))) :when (changed? m)]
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
            clean! #(do (run! (fn [^java.lang.ProcessHandle p] (.destroyForcibly p))
                              (iterator-seq (.iterator (.descendants (java.lang.ProcessHandle/current)))))
                        (sh "rm" "-rf" (str tmp)))]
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
