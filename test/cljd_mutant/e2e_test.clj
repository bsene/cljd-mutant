(ns cljd-mutant.e2e-test
  (:require [cljd-mutant.main :as main]
            [clojure.java.io :as io]
            [clojure.java.shell :refer [sh]]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]])
  (:import (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(defn- run [dir & args]
  (apply sh (concat (apply #'main/command @#'main/windows? args) [:dir (io/file dir)])))

(defn- sh! [dir & args]
  (let [{:keys [exit out err] :as result} (apply run dir args)]
    (when-not (zero? exit)
      (throw (ex-info (str "Command failed: " (str/join " " args) "\n" out "\n" err) result)))
    result))

(defn- spit-file! [root path content]
  (let [f (io/file root path)]
    (io/make-parents f)
    (spit f content :encoding "UTF-8")))

(defn- tiny-project!
  "Writes a project with two mutants: one the test catches, one it does not."
  [dir]
  (let [mutator (.getCanonicalPath (io/file "."))]
    (spit-file! dir "deps.edn"
                (pr-str {:paths ["src" "test"]
                         :deps {'tensegritics/clojuredart
                                {:git/url "https://github.com/Tensegritics/ClojureDart.git"
                                 :git/sha "8f9787e48f0559e61951f17e87e265072de30ce5"}}
                         :aliases {:cljd {:main-opts ["-m" "cljd.build"]}
                                   :mutant {:extra-deps {'io.github.bsene/cljd-mutant {:local/root mutator}}
                                            :main-opts ["-m" "cljd-mutant.main"]}}
                         :cljd/opts {:kind :dart :main 'acme.calc}}))
    (spit-file! dir "pubspec.yaml"
                (str "name: cljd_mutant_e2e\n"
                     "environment:\n"
                     "  sdk: '>=3.14.0 <4.0.0'\n"
                     "dev_dependencies:\n"
                     "  test: any\n"))
    (spit-file! dir "src/acme/calc.cljd"
                (str "(ns acme.calc)\n"
                     "\n"
                     "(defn twice [x]\n"
                     "  (* x 2))\n"
                     "\n"
                     "(defn same? [a b]\n"
                     "  (= a b))\n"))
    (spit-file! dir "test/acme/calc_test.cljd"
                (str "(ns acme.calc-test\n"
                     "  (:require [cljd.test :refer [deftest is]]\n"
                     "            [acme.calc :as calc]))\n"
                     "\n"
                     "(deftest twice-doubles\n"
                     "  (is (= 6 (calc/twice 3))))\n"))))

(deftest reports-one-killed-and-one-survived-mutant
  (let [dir (.toFile (Files/createTempDirectory "cljd-mutant-e2e" (make-array FileAttribute 0)))]
    (try
      (tiny-project! dir)
      (sh! dir "dart" "pub" "get")
      (let [{:keys [exit out err]} (run dir "clojure" "-M:mutant" "acme.calc" "--timeout" "300")
            output (str out "\n" err)]
        (is (zero? exit) (str "cljd-mutant failed:\n" output))
        (testing "one mutant is killed"
          (is (re-find #"killed\s+src/acme/calc\.cljd:4:\d+\s+\*\s+->\s+/" out)))
        (testing "one mutant survives"
          (is (re-find #"survived\s+src/acme/calc\.cljd:7:\d+\s+=\s+->\s+not=" out)))
        (is (str/includes? out "2 mutants, 2 selected"))
        (is (str/includes? out ":killed 1"))
        (is (str/includes? out ":survived 1"))
        (is (str/includes? out "Mutation score: 50.0%")))
      (finally (#'main/delete-tree! dir)))))
