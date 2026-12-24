# Getting started

First add the `:mutant` alias from the [README](../README.md#quick-start).

## The example

```clojure
(ns acme.price)

(defn discount [^int total]
  (if (and (>= total 100) (not (= total 666)))
    (- total 10)
    total))

(defn label [n]
  (cond
    (neg? n) "refund"
    (zero? n) "free"
    :else (str "EUR " n)))
```

## 1. List the mutants

```sh
clj -M:mutant acme.price --dry-run
```

This runs no tests. It finds 12 mutants, each with its file, line, column and change:

```text
src/acme/price.cljd:4:13  >=  ->  >
```

## 2. Test them

```sh
clj -M:mutant acme.price
```

```text
12 mutants, 12 selected
Compiling...
Running the unmutated tests...
killed    src/acme/price.cljd:4:8  and  ->  or
survived  src/acme/price.cljd:4:13  >=  ->  >
...

Survived:
  src/acme/price.cljd:4:13  >=  ->  >
  src/acme/price.cljd:10:5  (neg? n)  ->  false
  src/acme/price.cljd:11:5  (zero? n)  ->  true

 {:killed 9, :survived 3}
Mutation score: 75.0%
```

## 3. Cover the survivors

Each survivor names a missing test:

| Survivor             | Missing test                   |
| -------------------- | ------------------------------ |
| `>=` → `>`           | `discount` at exactly 100      |
| `(neg? n)` → `false` | `label` with a negative amount |
| `(zero? n)` → `true` | `label` with a positive amount |

```clojure
(deftest price-edges
  (is (= 90 (discount 100)))
  (is (= "refund" (label -1)))
  (is (= "EUR 5" (label 5))))
```

Run it again to confirm they are now killed. See [Reading the results](results.md) for survivors that are
not worth a test.
