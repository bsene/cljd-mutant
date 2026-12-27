# cljd-mutant

Mutation testing for [ClojureDart](https://github.com/Tensegritics/ClojureDart). It makes one small
change to your `.cljd` code, runs your tests, and tells you when they still pass. A change your tests
miss is a bug they would miss too.

```text
killed    src/acme/price.cljd:4:33  =  ->  not=
survived  src/acme/price.cljd:4:13  >=  ->  >
```

The operators follow [dart_mutant](https://dartmutant.dev/) and
[Infection](https://infection.github.io/), but they apply to ClojureDart forms rather
than the generated Dart, so every result is an expression you wrote.

## Quick start

You need the Clojure CLI, the Dart or Flutter SDK, and a project whose tests pass. It runs on macOS,
Linux and Windows. Add an alias to its `deps.edn`, next to the usual `:cljd` alias:

```clojure
:mutant {:extra-deps {io.github.bsene/cljd-mutant {:git/sha "13ecd0ef767a0a7c157a7dc4b87755f49f402619"}}
         :main-opts ["-m" "cljd-mutant.main"]}
```

```sh
clj -M:mutant acme.price --dry-run    # list the mutants
clj -M:mutant acme.price              # test them
clj -M:mutant --since main            # only the lines your branch changed
```

Your project is copied to a temporary directory and is never modified.

## Documentation

- [Getting started](docs/getting-started.md): a complete run on a small example
- [Command line](docs/command-line.md): arguments, options and exit codes
- [Mutation operators](docs/operators.md): what is changed and what is left alone
- [Reading the results](docs/results.md): what survivors mean and what to do about them
- [How it works](docs/how-it-works.md): design, and why it does not run dart_mutant
- [Compared with Infection](docs/compared-with-infection.md): what a mature PHP tool does differently
- [Troubleshooting](docs/troubleshooting.md): error messages and limits

## Develop

```sh
clj -M:test
```

`src/cljd_mutant/mutate.clj` finds the mutants and is pure. `src/cljd_mutant/main.clj` copies, compiles,
runs the tests and reports. The unit tests cover the first and `--since`; check the rest by running it on a project.

## License

[MIT](LICENSE)
