# BugFest2 (Java Bug Bash Project)

This Maven project contains **BugFest2.java** packed with compile-time and runtime bugs for you to fix.

## How to open & run

```bash
# Build (will fail until you fix things)
mvn -q -e -DskipTests package

# Run (after you fix compilation)
mvn -q exec:java -Dexec.args="100 debug"
```

Inputs referenced by the program are included in `src/main/resources`:
- `data.txt`
- `numbers.txt`
- `cfg.properties`
- A directory named `input.txt`

Feel free to modify or replace them while debugging.
