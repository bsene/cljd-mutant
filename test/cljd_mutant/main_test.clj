(ns cljd-mutant.main-test
  (:require [cljd-mutant.main :as main]
            [cljd-mutant.mutate :refer [mutants]]
            [clojure.java.io :as io]
            [clojure.java.shell :refer [sh]]
            [clojure.test :refer [deftest is testing]])
  (:import (java.nio.file Files LinkOption)
           (java.nio.file.attribute FileAttribute)))

(def ^:private null-device
  (if @#'main/windows? "NUL" "/dev/null"))

(defn- git! [dir & args]
  (let [{:keys [exit err]} (apply sh "git" "-c" "user.name=t" "-c" "user.email=t@example.com" "-c" "commit.gpgsign=false"
                                  "-c" (str "core.hooksPath=" null-device) (concat args [:dir dir]))]
    (assert (zero? exit) err)))

(defn- in-repo
  "Calls f with an app directory inside a repository whose main branch holds a.cljd."
  [f]
  (let [root (.toFile (Files/createTempDirectory "since" (make-array FileAttribute 0)))
        app (io/file root "app")]
    (try
      (.mkdirs app)
      (spit (io/file app "a.cljd") "(+ 1 2)\n(+ 3 4)\n(if (= a\n       b)\n  1 2)\n")
      (git! root "init" "-q" "-b" "main")
      (git! root "add" ".")
      (git! root "commit" "-qm" "first")
      (git! root "switch" "-qc" "feature")
      (f app)
      (finally (#'main/delete-tree! root)))))

(defn- changed [app file]
  (mapv (juxt :line :before) (filter (main/changed-since app "main" file) (mutants (slurp (io/file app file))))))

(deftest only-changed-lines
  (in-repo
   (fn [app]
     (is (= [] (changed app "a.cljd")) "nothing changed")
     (spit (io/file app "a.cljd") "(+ 1 2)\n(- 3 4)\n(if (= a\n       b)\n  1 2)\n")
     (is (= [[2 "-"]] (changed app "a.cljd")) "uncommitted")
     (git! app "commit" "-qam" "second")
     (is (= [[2 "-"]] (changed app "a.cljd")) "committed on the branch"))))

(deftest forms-spanning-a-changed-line
  (in-repo
   (fn [app]
     (spit (io/file app "a.cljd") "(+ 1 2)\n(+ 3 4)\n(if (= a\n       c)\n  1 2)\n")
     (is (= [[3 "(= a\n       c)"] [3 "(= a\n       c)"]] (changed app "a.cljd"))))))

(deftest deletions-add-nothing
  (in-repo
   (fn [app]
     (spit (io/file app "a.cljd") "(+ 1 2)\n(if (= a\n       b)\n  1 2)\n")
     (is (= [] (changed app "a.cljd"))))))

(deftest new-files-count-whole
  (in-repo
   (fn [app]
     (spit (io/file app "b.cljd") "(+ 1 2)\n(+ 3 4)\n")
     (is (= [[1 "+"] [2 "+"]] (changed app "b.cljd")) "untracked")
     (git! app "add" ".")
     (is (= [[1 "+"] [2 "+"]] (changed app "b.cljd")) "staged"))))

(deftest later-commits-on-the-base-are-not-yours
  (in-repo
   (fn [app]
     (git! app "switch" "-q" "main")
     (spit (io/file app "a.cljd") "(+ 1 9)\n(+ 3 4)\n(if (= a\n       b)\n  1 2)\n")
     (git! app "commit" "-qam" "elsewhere")
     (git! app "switch" "-q" "feature")
     (is (= [] (changed app "a.cljd"))))))

(deftest jobs
  (is (= [[1 2 3] [4 5]] (main/split 2 [1 2 3 4 5])))
  (is (= [[1] [2]] (main/split 8 [1 2])) "never an idle copy")
  (is (= 1.0 (:jobs (main/parse-args []))) "one at a time unless asked")
  (is (= 4.0 (:jobs (main/parse-args ["--jobs" "4"]))))
  (is (thrown-with-msg? clojure.lang.ExceptionInfo #"at least 1" (main/parse-args ["--jobs" "0"]))))

(deftest parallel-work
  (is (= [2 3 4] (main/in-parallel (fn [_ x] (inc x)) [1 2 3])) "results keep their order")
  (testing "a failure stops the others and is reported as itself"
    (let [stopped-seen (promise)]
      (is (thrown-with-msg? clojure.lang.ExceptionInfo #"boom"
                            (main/in-parallel (fn [stopped x]
                                                (if (= x 1)
                                                  (throw (ex-info "boom" {}))
                                                  (loop [n 0]
                                                    (cond @stopped (deliver stopped-seen true)
                                                          (< n 500) (do (Thread/sleep 10) (recur (inc n)))))))
                                              [0 1])))
      (is (true? (deref stopped-seen 0 false)) "and it waited for them"))))

(deftest copy-and-delete
  (let [root (.toFile (Files/createTempDirectory "copy" (make-array FileAttribute 0)))
        from (io/file root "from")
        to (io/file root "to")
        file (fn [& parts] (let [f (apply io/file root parts)]
                             (.mkdirs (.getParentFile f))
                             (spit f "x")
                             f))]
    (try
      (file "from" "deps.edn")
      (file "from" "src" "acme" "a.cljd")
      (file "from" "build" "out.bin")
      (file "from" ".git" "HEAD")
      (file "from" ".cpcache" "classpath.edn")
      (file "from" "src" ".git" "HEAD")
      (#'main/copy! from to)
      (is (.exists (io/file to "deps.edn")))
      (is (.exists (io/file to "src" "acme" "a.cljd")))
      (is (not (.exists (io/file to "build"))) "/build at the root is left out")
      (is (not (.exists (io/file to ".git"))))
      (is (not (.exists (io/file to ".cpcache"))))
      (is (not (.exists (io/file to "src" ".git"))))
      (#'main/delete-tree! to)
      (is (not (.exists to)))
      (finally (#'main/delete-tree! root)))))

(deftest copied-links
  (let [root (.toFile (Files/createTempDirectory "links" (make-array FileAttribute 0)))
        from (io/file root "from")
        to (io/file root "to")
        write! (fn [path text] (doto (io/file root path) io/make-parents (spit text)))
        link! (fn [path target]
                (Files/createSymbolicLink (.toPath (io/file root path)) (.toPath (io/file target)) (make-array FileAttribute 0)))
        real (fn [& parts] (.toFile (.toRealPath (.toPath (apply io/file parts)) (make-array LinkOption 0))))]
    (try
      (write! "from/src/a.cljd" "a")
      (write! "outside/lib/b.cljd" "b")
      (link! "from/src/up" "..")
      (link! "from/src/self" ".")
      (link! "from/absolute" (.getAbsolutePath (io/file from "src" "a.cljd")))
      (link! "from/out" "../outside")
      (link! "outside/lib/loop" "..")
      (link! "from/gone" "nowhere")
      (write! "from/build/out.bin" "o")
      (link! "from/built" "build")
      (#'main/copy! from to)
      (testing "a link into the project points into the copy"
        (is (= (real to) (real to "src" "up")))
        (is (= (real to "src") (real to "src" "self")))
        (is (= (real to "src" "a.cljd") (real to "absolute"))))
      (testing "a link out of the project is replaced by its content"
        (is (= (io/file (real to) "out" "lib" "b.cljd") (real to "out" "lib" "b.cljd")))
        (is (= "b" (slurp (io/file to "out" "lib" "b.cljd"))))
        (is (not (.exists (io/file to "out" "lib" "loop"))) "and does not recurse"))
      (testing "a link to a folder the copy leaves out is replaced by its content"
        (is (not (.exists (io/file to "build"))))
        (is (= (io/file (real to) "built" "out.bin") (real to "built" "out.bin")))
        (is (= "o" (slurp (io/file to "built" "out.bin")))))
      (testing "a dangling link is skipped"
        (is (not-any? #{"gone"} (.list to))))
      (#'main/delete-tree! to)
      (is (= "a" (slurp (io/file from "src" "a.cljd"))) "deleting the copy leaves the project alone")
      (is (= "b" (slurp (io/file root "outside" "lib" "b.cljd"))))
      (finally (#'main/delete-tree! root)))))

(deftest windows-commands
  (is (= ["cmd.exe" "/c" "flutter" "test"] (#'main/command true "flutter" "test")))
  (is (= ["cmd.exe" "/c" "clojure" "-M:cljd" "watch"] (#'main/command true "clojure" "-M:cljd" "watch")))
  (is (= ["git" "status"] (#'main/command true "git" "status")) "git is an executable")
  (is (= ["clojure" "-M:cljd" "watch"] (#'main/command false "clojure" "-M:cljd" "watch"))))

(deftest sources-use-forward-slashes
  (let [root (.toFile (Files/createTempDirectory "sources" (make-array FileAttribute 0)))]
    (try
      (let [f (io/file root "src" "acme" "price.cljd")]
        (.mkdirs (.getParentFile f))
        (spit f "(+ 1 2)"))
      (is (= ["src/acme/price.cljd"] (#'main/sources root ["src"])))
      (finally (#'main/delete-tree! root)))))

(deftest sources-through-links
  (let [root (.toFile (Files/createTempDirectory "sources" (make-array FileAttribute 0)))
        write! (fn [path] (doto (io/file root path) io/make-parents (spit "(+ 1 2)")))
        link! (fn [path target]
                (Files/createSymbolicLink (.toPath (io/file root path)) (.toPath (io/file target)) (make-array FileAttribute 0)))]
    (try
      (write! "app/src/acme/price.cljd")
      (write! "shared/util.cljd")
      (link! "app/src/up" "..")
      (link! "app/src/aaa" "acme")
      (link! "app/src/shared" "../../shared")
      (link! "app/src/acme/.#price.cljd" "nobody@host.123") ; an Emacs lock file, which points nowhere
      (is (= ["src/acme/price.cljd" "src/shared/util.cljd"] (sort (#'main/sources (io/file root "app") ["src"]))))
      (finally (#'main/delete-tree! root)))))

(deftest bad-refs
  (in-repo
   (fn [app]
     (is (thrown-with-msg? clojure.lang.ExceptionInfo #"--since failed.*nope" (main/changed-since app "nope" "a.cljd")))
     (testing "an option is not a ref"
       (is (thrown-with-msg? clojure.lang.ExceptionInfo #"needs a branch" (main/parse-args ["--since" "--dry-run"])))
       (is (thrown-with-msg? clojure.lang.ExceptionInfo #"needs a branch" (main/parse-args ["--since"])))))))
