(ns cljd-mutant.mutate
  "Finds mutation points in ClojureDart source. Operators follow dart_mutant's."
  (:require [clojure.string :as str]
            [rewrite-clj.zip :as z]))

(def ^:private swaps
  {"+" ["-"], "-" ["+"], "*" ["/"], "/" ["*"], "inc" ["dec"], "dec" ["inc"]
   "<" ["<=" ">"], "<=" ["<" ">"], ">" [">=" "<"], ">=" [">" "<"]
   "=" ["not="], "not=" ["="], "and" ["or"], "or" ["and"]})

(def ^:private conditionals #{"if" "if-not" "when" "when-not"})
(def ^:private inert-heads #{"ns" "quote" "comment" "defmacro"})
(def ^:private inert-tags #{:quote :syntax-quote :uneval :regex})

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
     (when (and op (str/ends-with? op "!")) [(change loc (if lambda? "#(do nil)" "nil"))]))))

(defn- walk [loc]
  (let [tag (z/tag loc)
        head (when (= :list tag) (some-> (first (children loc)) z/string))]
    (cond
      (or (inert-tags tag) (inert-heads head) (ignored? loc)) nil
      (#{"true" "false"} (z/string loc)) [(change loc (if (= "true" (z/string loc)) "false" "true"))]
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
