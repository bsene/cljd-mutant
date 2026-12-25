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

This runs no tests. It finds 16 mutants, each with its file, line, column and change:

```text
src/acme/price.cljd:4:13  >=  ->  >
```

## 2. Test them

```sh
clj -M:mutant acme.price
```

```text
16 mutants, 16 selected
Compiling and running the unmutated tests in 1 copy...
killed    src/acme/price.cljd:4:8  and  ->  or
survived  src/acme/price.cljd:4:13  >=  ->  >
...

Survived:
  src/acme/price.cljd:4:13  >=  ->  >
  src/acme/price.cljd:4:22  100  ->  101
  src/acme/price.cljd:4:22  100  ->  99
  src/acme/price.cljd:4:41  666  ->  667
  src/acme/price.cljd:4:41  666  ->  665
  src/acme/price.cljd:10:5  (neg? n)  ->  false
  src/acme/price.cljd:11:5  (zero? n)  ->  true

 {:killed 9, :survived 7}
Mutation score: 56.3%
```

## 3. Cover the survivors

Each survivor names a missing test:

| Survivor             | Missing test                   |
| -------------------- | ------------------------------ |
| `>=` → `>`           | `discount` at exactly 100      |
| `100` → `101`, `99`  | `discount` at 100 and at 99    |
| `666` → `667`, `665` | `discount` at exactly 666      |
| `(neg? n)` → `false` | `label` with a negative amount |
| `(zero? n)` → `true` | `label` with a positive amount |

```clojure
(deftest price-edges
  (is (= 90 (discount 100)))
  (is (= 99 (discount 99)))
  (is (= 666 (discount 666)))
  (is (= "refund" (label -1)))
  (is (= "EUR 5" (label 5))))
```

Run it again to confirm they are now killed. See [Reading the results](results.md) for survivors that are
not worth a test.
