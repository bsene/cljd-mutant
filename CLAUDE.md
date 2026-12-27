## Working with me

- If you are blocked, stop and ask me before reaching for a workaround.

## Preventing known defects

Each rule comes from a report in `docs/dantotsu/`. A report is obsolete once all its countermeasures and eradications have been applied; remove it then.

- A new test isn't done until it has run once. If you can't run it, say so first.
- When replacing an external tool, list what its flags do and write a test for each behaviour to keep.
- `file-seq` follows symlinks. Don't use it on user projects; use `files-under` in `main.clj`.
- `getCanonicalPath` doesn't resolve links on Windows. Resolve links with `Path.toRealPath`.

## Agent skills

- Adding or changing a mutation operator (`mutate.clj`), or Java interop in `main.clj` → `lisper`
- Covering the compile/run/report path, or adding CI → `testing`
- A wrong verdict, hang or leftover process → `dantotsu`, then `testing` for the regression test
