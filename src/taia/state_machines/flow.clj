(ns taia.state-machines.flow
  "`transition` as a core.async flow: the same steps and invokes, without the
  loop. Two procs in a cycle — :machine runs `step/step` (pure), :invoke runs
  `invoke/invoke-event` (the side effect) — so a slow :src blocks no caller.

  Messages carry the ctx (the procs keep none), so one flow serves any number
  of machine instances. One channel in, one out:

    in  [:machine :events]  {:ctx :event …}   sent with flow/inject
    out :out                {:ctx :event :entered :done? …}   one per microstep

  Any other key of a message (an :id, a reply promise, a trace context) rides
  along, through the invoke and back, onto every message out.

  With {:async? true} in the opts every microstep comes out, the last with
  :done? true; without it only that last one, the ctx `transition` would return.
  A step that throws, or a :src that throws something other than an ex-info
  (an ex-info is its :on-error), ends it: the last message carries the :error.

  Inside, [:machine :to-invoke] → [:invoke :from-machine] carries an invoke to
  run, and [:invoke :to-machine] → [:machine :from-invoke] the event it raised.
  The :invoke proc runs each :src through its :around-invoke, if given:
  `(fn [msg run] … (run) …)`, to set up a trace context, say.

  Send the next event for an instance only after its :done? message: otherwise
  it steps from an older ctx. Needs org.clojure/core.async with flow (an
  optional dependency)."
  (:require
   [clojure.core.async :as async]
   [clojure.core.async.flow :as flow]
   [hyperfiddle.rcf :refer [tests]]
   [spy.core :as spy]
   [taia.state-machines.invoke :as invoke]
   [taia.state-machines.state :as state]
   [taia.state-machines.step :as step]))

(defn machine-transform
  "One microstep for `msg` ({:ctx :event …}). Entering a state with an :invoke
  sends it on :to-invoke; otherwise the step is the last, :done?. The step goes
  to :out when it is the last, or for every step when the opts say :async?.
  A message that carries an :error (from the invoke), or a step that throws,
  goes out as the last, with the :error. Every other key of `msg` is kept."
  [{:keys [machine opts] :as proc-state} _in {:keys [ctx event error] :as msg}]
  [proc-state
   (if error
     {:out [(assoc msg :done? true)]}
     (try
       (let [result (step/step {:machine machine :ctx ctx :event event :opts opts})
             invoke-config (state/entered-invoke machine result opts)
             done? (nil? invoke-config)
             stepped (assoc msg :ctx (:ctx result))]
         (merge (when (or done? (:async? opts))
                  {:out [(assoc stepped :entered (:entered result) :done? done?)]})
                (when invoke-config
                  {:to-invoke [(-> stepped
                                   (dissoc :entered :done?)
                                   (assoc :invoke invoke-config))]})))
       (catch Throwable e
         {:out [(assoc msg :error e :done? true)]})))])

(defn- run-directly [_msg run] (run))

(defn invoke-transform
  "Runs the invoke on the ctx without the state key, as `transition` does,
  through :around-invoke when there is one, and sends the message back to the
  machine with the event it raised in place of the invoke. A :src that throws
  something other than an ex-info sends it back with the :error instead."
  [{:keys [opts around-invoke] :or {around-invoke run-directly} :as proc-state}
   _in
   {:keys [ctx invoke] :as msg}]
  (let [run #(invoke/invoke-event invoke (dissoc ctx (state/state-key-from-opts opts)) opts)
        back (dissoc msg :invoke)]
    [proc-state
     {:to-machine [(try
                     (assoc back :event (around-invoke msg run))
                     (catch Throwable e
                       (assoc back :error e)))]}]))

(def machine-step
  (flow/map->step
   {:describe (fn []
                {:params {:machine "the machine definition"
                          :opts "transition opts (:state-key, :trace-fn, :action-trace-fn) and :async?"
                          :out-ch "the flow's out: {:ctx :event :entered :done? …} per microstep"}
                 :ins {:events "{:ctx :event …}: an event sent in (flow/inject)"
                       :from-invoke "{:ctx :event …}: the event an invoke raised (or its :error)"}
                 :outs {:to-invoke "{:ctx :invoke …}: a state with an :invoke was entered"}
                 :workload :compute})
    :init (fn [{:keys [machine opts out-ch]}]
            {:machine machine
             :opts (or opts {})
             ::flow/out-ports {:out out-ch}})
    :transform #'machine-transform}))

(def invoke-step
  (flow/map->step
   {:describe (fn []
                {:params {:opts "transition opts (:state-key, :trace-fn)"
                          :around-invoke "optional: (fn [msg run] …) runs each :src, calling (run)"}
                 :ins {:from-machine "{:ctx :invoke …}: an invoke to run"}
                 :outs {:to-machine "{:ctx :event …}: the [:on-done r] / [:on-error ex-data] it raised, or an :error"}
                 :workload :io})
    :init (fn [{:keys [opts around-invoke]}]
            (cond-> {:opts (or opts {})}
              around-invoke (assoc :around-invoke around-invoke)))
    :transform #'invoke-transform}))

(defn machine-flow
  "A flow config (for `flow/create-flow`) running `machine`: events injected at
  [:machine :events] as `{:ctx :event …}`, steps out on `out-ch` — every one
  with {:async? true} in `opts`, else only the last (:done? true). Each :src runs
  through `around-invoke` when given. Keep `out-ch` drained: the machine waits
  on a full channel."
  [machine {:keys [opts out-ch around-invoke]}]
  {:procs {:machine {:proc (flow/process #'machine-step)
                     :args {:machine machine :opts opts :out-ch out-ch}}
           :invoke {:proc (flow/process #'invoke-step)
                    :args (cond-> {:opts opts}
                            around-invoke (assoc :around-invoke around-invoke))}}
   :conns [[[:machine :to-invoke] [:invoke :from-machine]]
           [[:invoke :to-machine] [:machine :from-invoke]]]})

;;; Tests — machine-transform. step/step is stubbed: what a step does is tested
;;; in its namespace; here, where its result goes.

(tests
 "a step that enters a state with an :invoke: :to-invoke, nothing out"
 (with-redefs [step/step (spy/stub {:ctx {:_state :B :a 1} :entered :B})]
   (machine-transform {:machine {:states {:A {} :B {:invoke {:src :s}} :C {}}}
                       :opts {:o 1}}
                      :events
                      {:id 7 :ctx {:_state :A} :event [:GO {}]})
   := [{:machine {:states {:A {} :B {:invoke {:src :s}} :C {}}}
        :opts {:o 1}}
       {:to-invoke [{:id 7 :ctx {:_state :B :a 1} :event [:GO {}] :invoke {:src :s}}]}]
   (spy/called-once-with? step/step {:machine {:states {:A {} :B {:invoke {:src :s}} :C {}}}
                                     :ctx {:_state :A}
                                     :event [:GO {}]
                                     :opts {:o 1}})
   := true))

(tests
 "a step that enters a state without an :invoke: the last, out with :done?"
 (with-redefs [step/step (spy/stub {:ctx {:_state :C} :entered :C})]
   (machine-transform {:machine {:states {:A {} :B {:invoke {:src :s}} :C {}}}
                       :opts {:o 1}}
                      :from-invoke
                      {:id 7 :ctx {:_state :B} :event [:on-done {}]})
   := [{:machine {:states {:A {} :B {:invoke {:src :s}} :C {}}}
        :opts {:o 1}}
       {:out [{:id 7 :ctx {:_state :C} :event [:on-done {}] :entered :C :done? true}]}])

 "a step that stays in a state with an :invoke: the last too, the invoke does not run again"
 (with-redefs [step/step (spy/stub {:ctx {:_state :B :t 1} :entered nil})]
   (machine-transform {:machine {:states {:A {} :B {:invoke {:src :s}} :C {}}}
                       :opts {:o 1}}
                      :events
                      {:id 7 :ctx {:_state :B} :event [:TOUCH {}]})
   := [{:machine {:states {:A {} :B {:invoke {:src :s}} :C {}}}
        :opts {:o 1}}
       {:out [{:id 7 :ctx {:_state :B :t 1} :event [:TOUCH {}] :entered nil :done? true}]}]))

(tests
 ":async? in the opts: a step before the last goes out too, not :done?"
 (with-redefs [step/step (spy/stub {:ctx {:_state :B :a 1} :entered :B})]
   (machine-transform {:machine {:states {:A {} :B {:invoke {:src :s}} :C {}}}
                       :opts {:o 1 :async? true}}
                      :events
                      {:id 7 :ctx {:_state :A} :event [:GO {}]})
   := [{:machine {:states {:A {} :B {:invoke {:src :s}} :C {}}}
        :opts {:o 1 :async? true}}
       {:out [{:id 7 :ctx {:_state :B :a 1} :event [:GO {}] :entered :B :done? false}]
        :to-invoke [{:id 7 :ctx {:_state :B :a 1} :event [:GO {}] :invoke {:src :s}}]}])

 (with-redefs [step/step (spy/stub {:ctx {:_state :C} :entered :C})]
   (machine-transform {:machine {:states {:A {} :B {:invoke {:src :s}} :C {}}}
                       :opts {:o 1 :async? true}}
                      :from-invoke
                      {:id 7 :ctx {:_state :B} :event [:on-done {}]})
   := [{:machine {:states {:A {} :B {:invoke {:src :s}} :C {}}}
        :opts {:o 1 :async? true}}
       {:out [{:id 7 :ctx {:_state :C} :event [:on-done {}] :entered :C :done? true}]}]))

(tests
 "the message's other keys ride along, on :out and :to-invoke; an earlier step's :entered / :done? do not"
 (def ^:private reply (promise))
 (with-redefs [step/step (spy/stub {:ctx {:_state :B} :entered :B})]
   (machine-transform {:machine {:states {:A {} :B {:invoke {:src :s}} :C {}}}
                       :opts {:o 1 :async? true}}
                      :events
                      {:ctx {:_state :A} :event [:GO {}] :reply reply :trace {:t 1}})
   := [{:machine {:states {:A {} :B {:invoke {:src :s}} :C {}}}
        :opts {:o 1 :async? true}}
       {:out [{:ctx {:_state :B} :event [:GO {}] :reply reply :trace {:t 1} :entered :B :done? false}]
        :to-invoke [{:ctx {:_state :B} :event [:GO {}] :reply reply :trace {:t 1} :invoke {:src :s}}]}]))

(tests
 "a step that throws: the last message, with the :error and the ctx it stepped from"
 (def ^:private boom (Exception. "boom"))
 (with-redefs [step/step (fn [_] (throw boom))]
   (machine-transform {:machine {:states {:A {} :B {:invoke {:src :s}} :C {}}}
                       :opts {:o 1}}
                      :events
                      {:id 7 :ctx {:_state :A} :event [:GO {}]})
   := [{:machine {:states {:A {} :B {:invoke {:src :s}} :C {}}}
        :opts {:o 1}}
       {:out [{:id 7 :ctx {:_state :A} :event [:GO {}] :error boom :done? true}]}])

 "a message with an :error (an invoke's): out as the last, no step"
 (with-redefs [step/step (spy/spy)]
   (machine-transform {:machine {:states {:A {} :B {:invoke {:src :s}} :C {}}}
                       :opts {:o 1 :async? true}}
                      :from-invoke
                      {:id 7 :ctx {:_state :B} :error boom})
   := [{:machine {:states {:A {} :B {:invoke {:src :s}} :C {}}}
        :opts {:o 1 :async? true}}
       {:out [{:id 7 :ctx {:_state :B} :error boom :done? true}]}]
   (spy/not-called? step/step) := true))

;;; Tests — invoke-transform. invoke/invoke-event is stubbed: what it raises is
;;; tested in its namespace.

(tests
 "the invoke runs on the ctx without the state key; the message goes back with
  the event in place of the invoke, its other keys kept"
 (with-redefs [invoke/invoke-event (spy/stub [:on-done {:v 1}])]
   (invoke-transform {:opts {:state-key :st}}
                     :from-machine
                     {:id 7 :ctx {:st :B :a 1} :event [:GO {}] :invoke {:src :s}})
   := [{:opts {:state-key :st}}
       {:to-machine [{:id 7 :ctx {:st :B :a 1} :event [:on-done {:v 1}]}]}]
   (spy/called-once-with? invoke/invoke-event {:src :s} {:a 1} {:state-key :st}) := true))

(tests
 ":around-invoke runs the invoke: it gets the message and the run fn, its result is the event"
 (def ^:private around (spy/spy (fn [_msg run] (run))))
 (with-redefs [invoke/invoke-event (spy/stub [:on-done {:v 1}])]
   (invoke-transform {:opts {} :around-invoke around}
                     :from-machine
                     {:ctx {:_state :B} :invoke {:src :s} :trace {:t 1}})
   := [{:opts {} :around-invoke around}
       {:to-machine [{:ctx {:_state :B} :trace {:t 1} :event [:on-done {:v 1}]}]}]
   (first (spy/first-call around)) := {:ctx {:_state :B} :invoke {:src :s} :trace {:t 1}}))

(tests
 "a :src that throws something other than an ex-info: back with the :error, no event"
 (def ^:private boom (Exception. "boom"))
 (with-redefs [invoke/invoke-event (fn [_ _ _] (throw boom))]
   (invoke-transform {:opts {}} :from-machine {:id 7 :ctx {:_state :B} :event [:GO {}] :invoke {:src :s}})
   := [{:opts {}}
       {:to-machine [{:id 7 :ctx {:_state :B} :event [:GO {}] :error boom}]}]))

;;; Tests — machine-flow

(tests
 "the two procs in a cycle; the out channel, opts and :around-invoke go to their args"
 (def ^:private out-ch (async/chan))
 (def ^:private around (fn [_ run] (run)))
 (let [config (machine-flow {:states {}} {:opts {:o 1} :out-ch out-ch :around-invoke around})]
   (:conns config) := [[[:machine :to-invoke] [:invoke :from-machine]]
                       [[:invoke :to-machine] [:machine :from-invoke]]]
   (get-in config [:procs :machine :args])
   := {:machine {:states {}} :opts {:o 1} :out-ch out-ch}
   (get-in config [:procs :invoke :args]) := {:opts {:o 1} :around-invoke around})

 "no :around-invoke: none in the invoke's args"
 (get-in (machine-flow {:states {}} {:out-ch out-ch}) [:procs :invoke :args]) := {:opts nil})

(tests
 "init: the out channel is the :out port; no opts given is {}; :around-invoke kept when given"
 (def ^:private out-ch (async/chan))
 (def ^:private around (fn [_ run] (run)))
 (machine-step {:machine {:states {}} :out-ch out-ch})
 := {:machine {:states {}} :opts {} ::flow/out-ports {:out out-ch}}
 (invoke-step {}) := {:opts {}}
 (invoke-step {:opts {:o 1} :around-invoke around}) := {:opts {:o 1} :around-invoke around})
