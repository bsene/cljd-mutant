# Mutation operators

Each mutant contains exactly one change.

| Code                                      | Becomes                                         |
| ----------------------------------------- | ----------------------------------------------- |
| `(+ a b)` / `(- a b)`                     | each other                                      |
| `(* a b)` / `(/ a b)`                     | each other                                      |
| `(inc a)` / `(dec a)`                     | each other                                      |
| `(< a b)`                                 | `(<= a b)`, `(> a b)`                           |
| `(<= a b)`                                | `(< a b)`, `(> a b)`                            |
| `(> a b)`                                 | `(>= a b)`, `(< a b)`                           |
| `(>= a b)`                                | `(> a b)`, `(< a b)`                            |
| `(= a b)` / `(not= a b)`                  | each other                                      |
| `(and a b)` / `(or a b)`                  | each other                                      |
| `(if c a b)`                              | `(if true a b)`, `(if false a b)`               |
| `if-not`, `when`, `when-not`              | the same, on their test                         |
| `(cond a 1 b 2 :else 3)`                  | each test except `:else`, as `true` and `false` |
| `(not a)`                                 | `a`                                             |
| `(save! a)`                               | `nil`                                           |
| `#(save! %)`                              | `#(do % nil)`                                   |
| `true` / `false`                          | each other                                      |
| `(mod a b)`, `rem`, `quot`                | `(* a b)`                                       |
| `bit-and` / `bit-or`                      | each other                                      |
| `bit-xor`                                 | `bit-and`                                       |
| `bit-shift-left` / `bit-shift-right`      | each other                                      |
| `(.round x)`, `(.floor x)`, `(.ceil x)`   | each of the other two                           |
| `(>= a 10)`, any comparison with a number | `(>= a 11)`, `(>= a 9)`                         |
| `(compare a b)`                           | `(compare b a)`                                 |
| `(every? f xs)`, `(not-any? f xs)`        | `true`                                          |
| `for`, `doseq`, `dotimes`, `while`        | `nil`                                           |
| `(throw e)`                               | `nil`                                           |
| `(finally ...)`                           | `(finally nil)`                                 |
| `#"^a$"`                                  | `#"a$"`, `#"^a"`                                |

## Calls that are unwrapped

These become the collection or string they work on, as if the call did nothing:

| Code                                                                             | Becomes |
| -------------------------------------------------------------------------------- | ------- |
| `(filter f xs)`, `remove`, `sort-by`, `take`, `drop`, `take-while`, `drop-while` | `xs`    |
| `(sort xs)`, `reverse`, `distinct`, `dedupe`, `rest`, `butlast`                  | `xs`    |
| `(str/trim s)`, `triml`, `trimr`, `upper-case`, `lower-case`, `capitalize`       | `s`     |
| `(merge a b)`, `(concat a b)`                                                    | `a`     |

In a threading macro or as a transducer the input is not in the call, so `(->> xs (filter f))` becomes
`(->> xs identity)`. String functions are recognised only under the usual `str/` alias.

## Side effects

Any call whose name ends in `!` counts as a side effect, including `swap!` and `reset!`. In
`(swap! s update :n inc)` the whole call becomes `nil`.

## What is left alone

- Strings, keywords, and numbers outside comparisons.
- `ns`, `comment` and `defmacro` forms.
- Quoted and syntax-quoted code, `#_` forms and metadata.
- Operators passed as values: `(reduce + xs)` and `(-> x inc)` give nothing, but `(-> x (+ 1))` does.
- The bindings and tests of `if-let` and `when-let`. The code inside them is still mutated.
- Forms marked `#_:cljd-mutant/ignore`. See [Survivors you can ignore](results.md#survivors-you-can-ignore).

Two changes that produce the same file are counted once.

## Where they come from

The first set follows [dart_mutant](https://dartmutant.dev/). Most of the others are adapted from
[Infection](https://infection.github.io/guide/mutators.html). Its PHP-specific mutators have no equivalent
here, and a few were left out on purpose: numbers outside comparisons and removed list items mostly change
sizes and layout in a Flutter app, and unwrapping `map` usually breaks types, which any test notices.
