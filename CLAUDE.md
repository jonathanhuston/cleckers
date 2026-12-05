# Cleckers

American checkers for the Mac, human against computer, built to try Clojure with Humble UI.
The design is `docs/superpowers/specs/2026-12-04-cleckers-design.md`, the plan
`docs/superpowers/plans/2026-12-04-cleckers.md`, what was learned on the way `docs/risk-check.md`,
the original handoff `docs/handoff-2026-12-04.md`.

## Commands

```sh
clojure -Srepro -M:run                       # the window
clojure -Srepro -M:dev -m cleckers.dev --port 5555   # the window, a socket REPL, (cleckers.dev/reload)
clojure -Srepro -M:test                      # clojure.test
```

Always `-Srepro`: the user-level `deps.edn` adds ClojureScript and rebel-readline otherwise.
