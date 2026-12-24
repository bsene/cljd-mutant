# Reading the results

| Status     | Meaning                                          | Scored         |
| ---------- | ------------------------------------------------ | -------------- |
| `killed`   | A test failed, so the change was noticed         | yes            |
| `timeout`  | The tests ran past `--timeout`, often a loop     | yes, as caught |
| `survived` | Every test passed, so nothing noticed the change | yes            |
| `invalid`  | The mutant did not compile                       | no             |

```text
score = (killed + timeout) / (killed + timeout + survived)
```

## What to do with a survivor

1. **Read the line.** Would a user notice that change? If so, a test is missing.
2. **Check that a test reaches the code.** If every mutant in a namespace survives, probably none does. On
   one app, a screen with no tests scored 0 of 29; one widget test for that screen brought it to 24 of 29.
3. **Assert the outcome.** If tests run the code but mutants survive, they may not check the result. For a
   removed `(save! x)`, check what was saved.
4. **Test boundaries.** `>=` → `>` only dies when a test uses the exact limit.

## Survivors you can ignore

- **Cosmetic code**: `.bold true` → `.bold false`, or a condition that only adds spacing.
- **Equivalent mutants**: the changed code behaves the same for every possible input.

There is no way to exclude them yet, so 100% is rarely a sensible target. Choose `--min` from the score you
have once the useful survivors are covered.

## Flaky tests

A test that fails at random counts as a kill and hides a gap. Fix flaky tests before trusting a score.
