# Mutation operators

Each mutant contains exactly one change.

| Code                         | Becomes                                         |
| ---------------------------- | ----------------------------------------------- |
| `(+ a b)` / `(- a b)`        | each other                                      |
| `(* a b)` / `(/ a b)`        | each other                                      |
| `(inc a)` / `(dec a)`        | each other                                      |
| `(< a b)`                    | `(<= a b)`, `(> a b)`                           |
| `(<= a b)`                   | `(< a b)`, `(> a b)`                            |
| `(> a b)`                    | `(>= a b)`, `(< a b)`                           |
| `(>= a b)`                   | `(> a b)`, `(< a b)`                            |
| `(= a b)` / `(not= a b)`     | each other                                      |
| `(and a b)` / `(or a b)`     | each other                                      |
| `(if c a b)`                 | `(if true a b)`, `(if false a b)`               |
| `if-not`, `when`, `when-not` | the same, on their test                         |
| `(cond a 1 b 2 :else 3)`     | each test except `:else`, as `true` and `false` |
| `(not a)`                    | `a`                                             |
| `(save! a)`                  | `nil`                                           |
| `#(save! %)`                 | `#(do nil)`                                     |
| `true` / `false`             | each other                                      |

Any call whose name ends in `!` counts as a side effect, including `swap!` and `reset!`. In
`(swap! s update :n inc)` the whole call becomes `nil`.

## What is left alone

- Strings, numbers and keywords.
- `ns`, `comment` and `defmacro` forms.
- Quoted and syntax-quoted code, `#_` forms, regular expressions and metadata.
- Operators passed as values: `(reduce + xs)` and `(-> x inc)` give nothing, but `(-> x (+ 1))` does.
- The bindings and tests of `if-let` and `when-let`. The code inside them is still mutated.
- Forms marked `#_:cljd-mutant/ignore`. See [Survivors you can ignore](results.md#survivors-you-can-ignore).

Two changes that produce the same file are counted once.
