# Compared with Infection

[Infection](https://infection.github.io/) is a mature mutation testing tool for PHP. It is a useful reference
for what cljd-mutant does and does not do. The language decides which one you use: neither can read the
other's code.

This page describes Infection 0.35.16, from its documentation and source, in December 2026.

|                      | Infection                                                                         | cljd-mutant                           |
| -------------------- | --------------------------------------------------------------------------------- | ------------------------------------- |
| Language             | PHP 8.3+                                                                          | ClojureDart                           |
| Maturity             | Since 2017, widely used                                                           | New, only run on macOS                |
| What it changes      | The PHP syntax tree                                                               | ClojureDart forms                     |
| Mutators             | About 110, configurable, plus custom ones                                         | [About 25 kinds](operators.md), fixed |
| Applying a mutant    | Swaps the file as PHP loads it                                                    | Recompiles in a copy of the project   |
| Tests run per mutant | Test files covering the line, or only the cases with `--only-covering-test-cases` | The whole suite                       |
| Code no test reaches | Skipped by default                                                                | Mutated, so it survives               |
| Coverage tool        | Needs Xdebug, phpdbg or pcov                                                      | None                                  |
| Parallel runs        | `--threads`                                                                       | `--jobs`                              |
| Only changed code    | `--git-diff-lines`                                                                | `--since main`                        |
| Ignoring a mutant    | `@infection-ignore-all` or configuration                                          | `#_:cljd-mutant/ignore`               |
| Reports              | Console, HTML, JSON, GitHub, GitLab                                               | Console                               |
| Minimum score        | `--min-msi`, `--min-covered-msi`                                                  | `--min`                               |

## The scores are not comparable

Infection counts errors and syntax errors as detected. cljd-mutant leaves mutants that do not compile out of
the score. Infection also reports a second score for covered code only, which cljd-mutant cannot do.

## Why cljd-mutant does not use coverage

Coverage is what lets Infection run only the relevant tests. Dart measures it on the generated code, which
maps poorly back to ClojureDart lines. Until that changes, `--since`, naming a namespace, `--sample` and `--jobs` are
the ways to keep a run short.
