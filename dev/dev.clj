(ns dev
  "Loaded at REPL start by `user`: enables RCF, so a `(tests …)` block runs when
  you evaluate it or load its namespace."
  (:require
   [hyperfiddle.rcf :as rcf]))

(rcf/enable!)
