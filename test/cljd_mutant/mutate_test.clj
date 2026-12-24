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
