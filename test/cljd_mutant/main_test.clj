(ns cljd-mutant.main-test
  (:require [cljd-mutant.main :as main]
            [cljd-mutant.mutate :refer [mutants]]
            [clojure.java.io :as io]
            [clojure.java.shell :refer [sh]]
            [clojure.test :refer [deftest is testing]])
  (:import (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(defn- git! [dir & args]
  (let [{:keys [exit err]} (apply sh "git" "-c" "user.name=t" "-c" "user.email=t@example.com" "-c" "commit.gpgsign=false"
                                  "-c" "core.hooksPath=/dev/null" (concat args [:dir dir]))]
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
      (finally (sh "rm" "-rf" (str root))))))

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

(deftest bad-refs
  (in-repo
   (fn [app]
     (is (thrown-with-msg? clojure.lang.ExceptionInfo #"--since failed.*nope" (main/changed-since app "nope" "a.cljd")))
     (testing "an option is not a ref"
       (is (thrown-with-msg? clojure.lang.ExceptionInfo #"needs a branch" (main/parse-args ["--since" "--dry-run"])))
       (is (thrown-with-msg? clojure.lang.ExceptionInfo #"needs a branch" (main/parse-args ["--since"])))))))
