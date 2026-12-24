# cljd-mutant

Mutation testing for [ClojureDart](https://github.com/Tensegritics/ClojureDart). It makes one small
change to your `.cljd` code, runs your tests, and tells you when they still pass.

The operators follow [dart_mutant](https://dartmutant.dev/), but they apply to ClojureDart forms rather
than the generated Dart, so every result is an expression you wrote.

## Use

Add an alias to your project's `deps.edn`:

```clojure
:mutant {:extra-deps {local/cljd-mutant {:local/root "/path/to/cljd-mutant"}}
         :main-opts ["-m" "cljd-mutant.main"]}
```

```sh
clj -M:mutant acme.price              # one namespace
clj -M:mutant acme.price --dry-run    # list the mutants only
clj -M:mutant --sample 30             # 30 random mutants from the whole project
clj -M:mutant acme.price --min 80     # exit 1 below 80%
clj -M:mutant acme.price --timeout 60 # seconds per test run, 120 by default
```

Your project needs the usual `:cljd` alias, and `rsync` must be installed. Tests can be `cljd.test` or
handwritten Dart: it runs `flutter test` or `dart test`, depending on `:kind`.

Exit codes: 0 done, 1 below `--min`, 2 could not run or nothing was scored.

## What it changes

| Code                                  | Becomes                               |
| ------------------------------------- | ------------------------------------- |
| `+ - * / inc dec`                     | the opposite operator                 |
| `< <= > >=`                           | the boundary, and the other direction |
| `=` `not=` `and` `or`                 | swapped                               |
| `if` `when` `cond` tests (and `-not`) | `true`, then `false`                  |
| `(not x)`                             | `x`                                   |
| `(save! x)`                           | `nil`                                 |
| `true` `false`                        | flipped                               |

Strings, `ns` forms, quoted code and macro definitions are left alone, and so are operators passed as
values, such as `(reduce + xs)`.

## How it works

It copies the project to a temporary directory and never writes to yours. There it keeps
`clj -M:cljd watch` running, so each mutant recompiles in a second or two. It stops if the unmutated
tests fail. A mutant that does not compile is listed separately and not scored.

## Limits

- One mutant at a time, each costing one full test run.
- `deps.edn` cannot use a relative `:local/root`, because the project is copied.
- Some mutants cannot be caught by any sensible test, for example cosmetic flags such as `.bold true`.

## Develop

```sh
clj -M:test
```
