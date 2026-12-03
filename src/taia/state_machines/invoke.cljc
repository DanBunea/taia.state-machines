(ns taia.state-machines.invoke
  "One invoke: runs its :src and picks its :on-done / :on-error handler, whose
  action it runs and whose target it returns. Moving to the target, and so
  chaining into its own invoke, is the interpreter's job. The behaviour is tested
  through `transition` in hierarchical-state-machine."
  (:require
   [taia.state-machines.state :as state]))

(defn- execute-invoke
  "Runs the invoke's :src (or the :trace-fn in `opts` in its place) on `ctx`:
  [:on-done result], or [:on-error ex-data] when it throws an ex-info."
  [invoke-config ctx opts]
  (let [trace-fn (:trace-fn opts)
        invoke-id (or (:id invoke-config) :unknown)]
    (try
      (let [result (if trace-fn
                     (trace-fn invoke-id (:src invoke-config) ctx)
                     ((:src invoke-config) ctx))]
        [:on-done result])
      (catch #?(:clj clojure.lang.ExceptionInfo :cljs ExceptionInfo) e
        [:on-error (ex-data e)]))))

(defn- choose-handler
  "The :on-done / :on-error config; among several options, the first whose :cond
  holds for (ctx, result)."
  [handlers ctx result]
  (if (state/has-multiple-options? handlers)
    (state/first-matching-option handlers ctx result)
    handlers))

(defn- handler-target [handler]
  (cond
    (map? handler)                            (:target handler)
    (or (vector? handler) (keyword? handler)) handler))

(defn- follow-handler
  "The invoke's handler for `event` (:on-done / :on-error): its action applied to
  `ctx`, and its target (nil when it has none)."
  [invoke-config ctx [event result] opts]
  (let [handler (choose-handler (get invoke-config event) ctx result)]
    {:ctx    (state/run-action opts (when (map? handler) (:actions handler)) ctx [event result])
     :target (handler-target handler)}))

(defn run
  "Runs the invoke of the state `ctx` is in and follows its handler, like an
  event: {:ctx ctx-after-action :target target-or-nil}. The ctx comes back
  without the state key; moving to the target (or staying) is the caller's job."
  [invoke-config ctx opts]
  (let [state-key (state/state-key-from-opts opts)]
    (follow-handler invoke-config
                    (dissoc ctx state-key :invoke)
                    (execute-invoke invoke-config (dissoc ctx state-key) opts)
                    opts)))
