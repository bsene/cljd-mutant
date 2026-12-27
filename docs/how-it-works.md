# How it works

1. **Find.** [rewrite-clj](https://github.com/clj-commons/rewrite-clj) parses each source file. Every
   mutant is the whole file with one form replaced; comments and layout stay as they were.
2. **Copy.** The project is copied to a temporary directory with the JDK's file API, without `/build`,
   `.git` and `.cpcache`. Your own files are never written to. A symlink into the project points into
   the copy, one that leads outside is replaced by its content, and a dangling one is skipped.
3. **Compile.** `clojure -M:cljd watch` starts in the copy and stays running, so later mutants recompile
   without starting a new JVM.
4. **Check the baseline.** The unmutated tests must pass, otherwise it stops.
5. **Test.** For each mutant it swaps the file, waits for the compiler's verdict and runs the tests. After
   each file it puts the original back in the copy.
6. **Clean up.** It stops the compiler, deletes the copy and prints the report.

With `--jobs N` the mutants are shared between N copies, each with its own compiler and its own check of the
unmutated tests. Copies never share files, so one mutant cannot affect the verdict on another.

## Why not run dart_mutant on the generated Dart

That was the first idea. Measured with dart_mutant 0.5.1 on a Flutter app of about 2,500 lines of
ClojureDart:

- It found 11,011 distinct mutants, against 611 when mutating the ClojureDart forms.
- One Clojure `if` became about ten Dart mutants, because truthiness compiles to a long condition.
- After strict filtering, 42 were sampled: 36 survived, and only 8 clearly pointed at the author's own
  logic.
- With parallel jobs, a survivor could be reported as killed
  ([dart_mutant#19](https://github.com/Nimblesite/dart_mutant/issues/19)).

dart_mutant remains the source of the operators, and is the tool to look at for handwritten Dart.
