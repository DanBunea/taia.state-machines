# CLAUDE.md — taia.state-machines

Plain deps.edn library: a hierarchical state machine as a data literal, interpreted by one pure
`transition` fn. Published as `io.github.danbunea/taia.state-machines`. Extracted from taia.ds
(`../taia.ds`, `components/state-machines`), which will depend on it.

## Commands

```shell
bb test          # Kaocha + RCF inline tests (clojure -M:test)
bb coverage      # under Cloverage → target/coverage/index.html
bb format        # cljfmt fix   (bb format:check to verify)
bb jar           # target/taia.state-machines-<version>.jar (:version "x.y.z" to override)
bb install       # jar + install into ~/.m2
bb deploy        # jar + deploy to Clojars (CLOJARS_USERNAME / CLOJARS_PASSWORD)
```

## Layout

- `src/taia/state_machines/core.cljc` — the public API: Malli-instrumented `transition`, the
  schemas, `make-machine-testable`.
- `hierarchical_state_machine.cljc` — the interpreter: finds the event's start point, runs its
  action, enters the target (`enter` loops through a chain of invokes). `invoke.cljc` — one
  invoke: runs `:src`, follows `:on-done` / `:on-error`, returns `{:ctx … :target …}`. `state.cljc` — helpers both share (state key, paths, nodes,
  options, actions). The invoke behaviour is tested through `transition`, in the interpreter ns.
  `domain.cljc` — Malli schemas.
  `mock_helpers.clj` — `make-machine-testable`. `test_helpers.cljc` — `test-machine`.
- `README.md` is the user documentation (cljdoc tree in `doc/cljdoc.edn`).

## Conventions

- Tests are inline RCF `(tests …)` blocks in `src` (no `deftest`); `src` is the Kaocha test path.
  Values bound with `def`, assertions top-level. rcf and spy are runtime deps because of this.
- Keep it application-agnostic: nothing about Datastar, HTTP or UI here.

## Git

- Never add a `Co-Authored-By:` trailer (or any other Claude / AI attribution line) to commit
  messages or pull request descriptions.
