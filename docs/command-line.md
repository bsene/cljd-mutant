# Command line

```text
clj -M:mutant [namespace ...] [options]
```

Run it from the project root, where `deps.edn` is.

With no namespace, it mutates every `.cljd` and `.cljc` file under `:paths`, except those that mention
`cljd.test`. Namespaces you name are always mutated.

| Option        | Default | Effect                                                     |
| ------------- | ------- | ---------------------------------------------------------- |
| `--dry-run`   | off     | List the mutants without compiling or testing              |
| `--since REF` | off     | Only mutate code changed since your branch left REF        |
| `--sample N`  | all     | Test N mutants picked at random                            |
| `--min N`     | 0       | Exit with 1 if the score is below N percent                |
| `--timeout N` | 120     | Seconds allowed for each test run, including the first one |

## Exit codes

| Code | Meaning                                                                           |
| ---- | --------------------------------------------------------------------------------- |
| 0    | Finished, and the score is at least `--min`, or `--since` found nothing to mutate |
| 1    | Finished, but the score is below `--min`                                          |
| 2    | Could not run, found no mutants, or none could be scored                          |

An unexpected error also exits with 1, but prints a stack trace instead of a score.

## Only what you changed

```sh
clj -M:mutant --since main --min 80
```

`--since` takes a branch, tag or commit. It compares your files with the point where your branch left it, so
later commits on `main` do not count as yours.

- Uncommitted changes count, and so does every line of an untracked or renamed file.
- A form that spans several lines counts if any of them changed.
- If you only deleted lines, there is nothing to mutate.
- When nothing is left to mutate it exits with 0, even with `--min`, so a documentation-only branch passes.
- It needs git 2.30 or later, and enough history to find where the branch started. In CI, a shallow clone
  usually has to be deepened first.

You can combine it with namespaces and `--sample`.

## Which tests run

It runs the whole suite for each mutant: `flutter test --fail-fast` when `:cljd/opts` has
`:kind :flutter`, and `dart test` when it has `:kind :dart`. Both `cljd.test` namespaces under `:paths`
and handwritten Dart tests in `test/` count.

## Keeping runs short

The time is roughly the number of mutants multiplied by one compile and one test run. On a small Flutter
app that was about 9 seconds per mutant. Use `--dry-run` to count them first, then work one namespace at a
time or use `--sample`. The sample changes on every run, so avoid combining it with a strict `--min`.
