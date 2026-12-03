# Changelog

## 0.1.0 — unreleased

- Extracted from taia.ds 0.5.0 (`components/state-machines`), behaviour unchanged.
- Namespaces renamed `taia.ds.state-machines.*` → `taia.state-machines.*`; the Polylith
  `interface` namespace is now `taia.state-machines.core`, and `interface.test-helpers` is gone
  (require `taia.state-machines.test-helpers`).
- `transition` docstring: an unhandled event logs a warning and returns the ctx unchanged (it
  used to claim it may throw).
- The interpreter is split: running one invoke lives in `taia.state-machines.invoke` (entering
  states and chaining invokes stay in the interpreter), the helpers both use in
  `taia.state-machines.state`. Behaviour unchanged; `transition`'s 3-arity no longer passes a stray
  `{:state-fn :_state}` opts map.
