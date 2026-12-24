# Troubleshooting

| Message                                   | Cause and fix                                                                  |
| ----------------------------------------- | ------------------------------------------------------------------------------ |
| `No deps.edn in ...`                      | Run it from the project root.                                                  |
| `deps.edn has no :cljd/opts :kind`        | Add `:cljd/opts {:kind :flutter :main your.main}`, or `:kind :dart`.           |
| `Relative :local/root is not supported`   | The copy would not find it. Use an absolute path or a git dependency.          |
| `No source file for namespace ...`        | Check the spelling, and that the file is under `:paths`.                       |
| `--since failed, git says: ...`           | Check that the branch exists locally. In a shallow clone, fetch more history.  |
| `The project does not compile.`           | Fix what `clj -M:cljd compile` reports.                                        |
| `The ClojureDart compiler gave no result` | The compiler stopped or stalled. Its last lines are printed below the message. |
| `The tests must pass before mutating`     | Run your suite and fix it. If the output is `timed out`, raise `--timeout`.    |
| `Copy failed`                             | Check that there is enough disk space.                                         |
| `Nothing was scored.`                     | No mutant compiled. They are listed above the message.                         |

## Limits

- Mutants run one at a time, and each costs a full test run.
- `deps.edn` cannot use a relative `:local/root`.
- Survivors cannot be excluded or marked as accepted.
- Only the operators in [Mutation operators](operators.md) exist; you cannot add or disable any.
- It has only been run on macOS.
