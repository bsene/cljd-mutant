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

- Each mutant costs a full test run, and `--jobs` only shortens that so far.
- `deps.edn` cannot use a relative `:local/root`.
- Only the operators in [Mutation operators](operators.md) exist; you cannot add or disable any.
- A folder outside the project that is linked twice has its files mutated once per link.
- `--since` is not tested with files reached through a link.
- If Windows refuses to create a link, its content is copied instead. This fallback is not tested.
- Runs on macOS, Linux and Windows. macOS is what it was written on; Linux and Windows use the same
  code paths but get less testing.
