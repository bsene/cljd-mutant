(ns cljd-mutant.mutate-test
  (:require [clojure.test :refer [deftest is]]
            [cljd-mutant.mutate :refer [mutants]]))

(defn- changes [src] (mapv (juxt :before :after) (mutants src)))

(deftest operators-in-call-position-are-swapped
  (is (= [["<" "<="] ["<" ">"]] (changes "(< a b)")))
  (is (= [["and" "or"]] (changes "(and a b)")))
  (is (= [] (changes "(reduce + xs)"))))

(deftest conditions-are-forced-both-ways
  (is (= [["x" "true"] ["x" "false"]] (changes "(if x 1 2)")))
  (is (= [["a" "true"] ["a" "false"]] (changes "(cond a 1 :else 2)"))))

(deftest negation-and-side-effects-are-removed
  (is (= [["(not x)" "x"]] (changes "(not x)")))
  (is (= [["(save! x)" "nil"]] (changes "(save! x)")))
  (is (= [["#(save! x)" "#(do nil)"]] (changes "#(save! x)")))
  (is (= [] (changes "#(not x)")))
  (is (= [] (changes "(defn save! [x] x)"))))

(deftest booleans-are-flipped-once
  (is (= [["true" "false"]] (changes "{:a true}")))
  (is (= [["true" "false"]] (changes "(if true 1 2)"))))

(deftest code-that-does-not-run-is-left-alone
  (is (= [] (changes "(ns a (:require [b :refer [c]]))")))
  (is (= [] (changes "'(< a b) #_(< a b) (comment (< a b)) (defmacro m [] `(< a b))")))
  (is (= [] (changes "^{:const true} x"))))

(deftest a-mutant-changes-one-place-and-keeps-the-rest-of-the-file
  (let [src "(ns a)\n\n;; note\n(defn f [^int n]\n  (if (>= n 3) \"many\" (str n)))\n"
        m (first (filter #(= ">" (:after %)) (mutants src)))]
    (is (= [5 8] [(:line m) (:col m)]))
    (is (= "(ns a)\n\n;; note\n(defn f [^int n]\n  (if (> n 3) \"many\" (str n)))\n" (:text m)))))

(deftest ignored-forms
  (is (= [["-" "+"]] (changes "#_:cljd-mutant/ignore (+ 1 (* 2 3)) (- 1 2)")) "the next form, all of it, and nothing after")
  (is (= [] (changes "(txt :muted? #_:cljd-mutant/ignore true)")))
  (is (= [["=" "not="]] (changes "(if #_:cljd-mutant/ignore c (= a b) d)")) "a condition")
  (is (= [["a" "true"] ["a" "false"]] (changes "(cond a 1 #_:cljd-mutant/ignore b 2)")))
  (is (= [["true" "false"]] (changes "(#_:cljd-mutant/ignore > a true)")) "an operator")
  (is (= [] (changes "#_ :cljd-mutant/ignore ; cosmetic\n#_:clj-kondo/ignore\n(+ 1 2)")) "spaces, comments and other markers between")
  (is (= 1 (count (changes "#_:clj-kondo/ignore (+ 1 2)"))) "other markers alone do nothing"))

(deftest discarded-forms-are-not-arguments
  (is (= ["(if #_x true a b)" "(if #_x false a b)"] (map :text (mutants "(if #_x c a b)"))))
  (is (= [["a" "true"] ["a" "false"] ["b" "true"] ["b" "false"]] (changes "(cond #_x a 1 b 2)")))
  (is (= [] (changes "(#_x comment (+ 1 2))"))))

(defn- texts [src] (mapv :text (mutants src)))

(deftest thresholds-move-by-one
  (is (= ["(<= a 5)" "(> a 5)" "(< a 6)" "(< a 4)"] (texts "(< a 5)")))
  (is (= [["=" "not="] ["-1" "0"] ["-1" "-2"]] (changes "(= a -1)")))
  (is (= [["10.0" "11.0"] ["10.0" "9.0"]] (drop 2 (changes "(>= a 10.0)"))))
  (is (= [["+" "-"]] (changes "(+ a 5)")) "only in comparisons")
  (is (= [] (changes "(gap 12.0)")))
  (is (= [["=" "not="]] (changes "(= a #_:cljd-mutant/ignore 5)"))))

(deftest more-operators
  (is (= [["mod" "*"]] (changes "(mod a b)")))
  (is (= [["bit-and" "bit-or"]] (changes "(bit-and a b)")))
  (is (= [[".round" ".floor"] [".round" ".ceil"]] (changes "(.round x)")))
  (is (= ["(compare b a)"] (texts "(compare a b)"))))

(deftest collection-and-string-calls-are-unwrapped
  (is (= ["xs"] (texts "(filter f xs)")))
  (is (= ["xs"] (texts "(reverse xs)")))
  (is (= ["s"] (texts "(str/trim s)")))
  (is (= ["a"] (texts "(merge a b)")))
  (is (= ["(->> xs identity)" ] (texts "(->> xs (filter f))")) "threaded")
  (is (= ["(into [] identity xs)"] (texts "(into [] (take 3) xs)")) "as a transducer")
  (is (= [] (texts "(->> xs (sort cmp))")) "cmp is not the collection")
  (is (= ["(-> s identity)"] (texts "(-> s (str/trim))")))
  (is (= [] (texts "(-> m (merge b))")) "the first map is not there to keep"))

(deftest loops-and-errors
  (is (= ["nil"] (texts "(doseq [x xs] (f x))")))
  (is (= ["nil"] (texts "(for [x xs] (f x))")))
  (is (= ["nil"] (texts "(throw e)")))
  (is (= ["(try a (finally nil))"] (texts "(try a (finally b))")))
  (is (= ["true"] (texts "(every? f xs)"))))

(deftest regex-anchors
  (is (= ["(f #\"a$\")" "(f #\"^a\")"] (texts "(f #\"^a$\")")))
  (is (= [] (texts "(f #\"[^a]\\$\")")) "a negated class and an escaped dollar are not anchors"))

(deftest removed-handlers-keep-their-arguments
  (is (= ["#(do nil)"] (texts "#(start! deck)")))
  (is (= ["#(do % nil)"] (texts "#(save! k %)")))
  (is (= ["#(do %2 %1 nil)"] (texts "#(save! %2 (f %1 %2))")))
  (is (= ["#(do nil)"] (texts "#(save! \"50 %\")")) "a percent sign in a string is not an argument"))
