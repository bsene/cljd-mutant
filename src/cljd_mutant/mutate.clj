(ns cljd-mutant.mutate
  "Finds mutation points in ClojureDart source. Operators follow dart_mutant's and Infection's."
  (:require [clojure.string :as str]
            [rewrite-clj.zip :as z]))

(def ^:private swaps
  {"+" ["-"], "-" ["+"], "*" ["/"], "/" ["*"], "inc" ["dec"], "dec" ["inc"]
   "<" ["<=" ">"], "<=" ["<" ">"], ">" [">=" "<"], ">=" [">" "<"]
   "=" ["not="], "not=" ["="], "and" ["or"], "or" ["and"]
   "mod" ["*"], "rem" ["*"], "quot" ["*"]
   "bit-and" ["bit-or"], "bit-or" ["bit-and"], "bit-xor" ["bit-and"]
   "bit-shift-left" ["bit-shift-right"], "bit-shift-right" ["bit-shift-left"]
   ".round" [".floor" ".ceil"], ".floor" [".round" ".ceil"], ".ceil" [".floor" ".round"]})

(def ^:private comparisons #{"<" "<=" ">" ">=" "=" "not="})

(def ^:private replaced-calls
  {"doseq" "nil", "for" "nil", "dotimes" "nil", "while" "nil", "throw" "nil", "finally" "(finally nil)"
   "every?" "true", "not-any?" "true"})

;; Calls replaced by the collection or string they work on, by the number of arguments they take.
(def ^:private unwrapped
  (merge (zipmap ["filter" "remove" "sort-by" "take" "drop" "take-while" "drop-while"] (repeat 2))
         (zipmap ["sort" "reverse" "distinct" "dedupe" "rest" "butlast"
                  "str/trim" "str/triml" "str/trimr" "str/upper-case" "str/lower-case" "str/capitalize"] (repeat 1))))

(def ^:private threads #{"->" "->>" "some->" "some->>" "cond->" "cond->>"})

(def ^:private conditionals #{"if" "if-not" "when" "when-not"})
(def ^:private inert-heads #{"ns" "quote" "comment" "defmacro"})
(def ^:private inert-tags #{:quote :syntax-quote :uneval})

(defn- discarded? [loc] (= :uneval (z/tag loc)))

(defn- children [loc]
  (remove discarded? (take-while some? (iterate z/right (z/down loc)))))

(defn- ignored?
  "Is loc marked with #_:cljd-mutant/ignore?"
  [loc]
  (->> (iterate z/left (z/left loc))
       (take-while #(and % (discarded? %)))
       (some #(= ":cljd-mutant/ignore" (z/string (z/down %))))))

(defn- change [loc after]
  (let [[line col] (z/position loc)]
    {:line line :col col :before (z/string loc) :after after
     :text (z/root-string (z/replace loc (z/node (z/of-string after))))}))

(defn- threaded? [loc] (contains? threads (some-> (z/up loc) children first z/string)))

(defn- unwrap
  "What is left of a call once it does nothing: its input, or identity when the input comes from a
  threading macro or a transducer."
  [loc op args]
  (let [arity (unwrapped op), n (count args)]
    (cond
      (and (#{"merge" "concat"} op) (< 1 n) (not (threaded? loc))) (z/string (first args))
      (nil? arity) nil
      (and (= n arity) (not (threaded? loc))) (z/string (last args))
      (= n (dec arity)) "identity")))

(defn- number-mutants [loc]
  (when-let [[_ whole fraction] (re-matches #"(-?\d+)(\.\d+)?" (z/string loc))]
    (for [step [1 -1]] (change loc (str (+ (bigdec (str whole fraction)) step))))))

(defn- regex-mutants [loc]
  (let [s (z/string loc)] ; #"..."
    (concat (when (str/starts-with? s "#\"^") [(change loc (str "#\"" (subs s 3)))])
            (when (re-find #"(?<!\\)(?:\\\\)*\$\"$" s) [(change loc (str (subs s 0 (- (count s) 2)) "\""))]))))

(defn- do-nothing
  "A #() that does nothing but takes the same arguments, or Dart would reject it where it is passed."
  [loc]
  (let [args (->> (iterate z/next (z/subzip loc))
                  (take-while (complement z/end?))
                  (map z/string)
                  (filter #(re-matches #"%(\d+|&)?" %))
                  distinct)]
    (str "#(do " (str/join " " (concat args ["nil"])) ")")))

(defn- call-mutants [loc]
  (let [[head & args] (children loc)
        lambda? (= :fn (z/tag loc))
        op (some-> head z/string)
        tests (cond (conditionals op) (take 1 args)
                    (= "cond" op) (remove #(= ":else" (z/string %)) (take-nth 2 args)))]
    (concat
     (when-not (some-> head ignored?) (map #(change head %) (swaps op)))
     (for [t (remove ignored? tests), b ["true" "false"] :when (not= b (z/string t))] (change t b))
     (when (and (not lambda?) (= "not" op) (= 1 (count args))) [(change loc (z/string (first args)))])
     (when (comparisons op) (mapcat number-mutants (remove ignored? args)))
     (when (and (= "compare" op) (= 2 (count args))) [(change loc (str "(compare " (z/string (second args)) " " (z/string (first args)) ")"))])
     (when-let [after (and (not lambda?) (or (replaced-calls op) (unwrap loc op args)))] [(change loc after)])
     (when (and op (str/ends-with? op "!")) [(change loc (if lambda? (do-nothing loc) "nil"))]))))

(defn- walk [loc]
  (let [tag (z/tag loc)
        head (when (= :list tag) (some-> (first (children loc)) z/string))]
    (cond
      (or (inert-tags tag) (inert-heads head) (ignored? loc)) nil
      (#{"true" "false"} (z/string loc)) [(change loc (if (= "true" (z/string loc)) "false" "true"))]
      (= :regex tag) (regex-mutants loc)
      (= :meta tag) (walk (last (children loc)))
      :else (concat (when (#{:list :fn} tag) (call-mutants loc))
                    (when (z/down loc) (mapcat walk (children loc)))))))

(defn mutants
  "Every mutant of src: {:line :col :before :after :text}, text being the whole mutated file."
  [src]
  (->> (z/of-string src {:track-position? true})
       (iterate z/right)
       (take-while some?)
       (mapcat walk)
       (reduce (fn [[seen out] m] (if (seen (:text m)) [seen out] [(conj seen (:text m)) (conj out m)])) [#{} []])
       second))
