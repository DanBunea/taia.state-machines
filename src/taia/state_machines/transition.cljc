(ns taia.state-machines.transition
  "`transition` (a macrostep): one step for the event sent; when a step enters a
  state with an :invoke, its :src runs here — the only side effect — and the event
  it raises is the next step, until a step enters no invoking state. The machine
  semantics end to end are in test/…/transition_test.cljc."
  (:require
   [hyperfiddle.rcf :refer [tests]]
   [spy.core :as spy]
   [taia.state-machines.invoke :as invoke]
   [taia.state-machines.state :as state]
   [taia.state-machines.step :as step]))

(defn- entered-invoke
  "The :invoke of the state a step entered; nil when it entered none (it stayed)."
  [machine {:keys [ctx entered]} opts]
  (when entered
    (:invoke (state/state-node machine (state/state-path ctx opts)))))

(defn transition
  ([machine ctx event]
   (transition machine ctx event {}))
  ([machine ctx event opts]
   (loop [ctx ctx
          event event]
     (let [result (step/step {:machine machine
                              :ctx ctx
                              :event event
                              :opts opts})
           new-ctx (:ctx result)]
       (if-let [invoke-config (entered-invoke machine result opts)]
         (recur new-ctx
                (invoke/invoke-event invoke-config
                                     (dissoc new-ctx (state/state-key-from-opts opts))
                                     opts))
         new-ctx)))))

;;; Tests — transition. step/step is stubbed and invoke/invoke-event spied: what a
;;; step does and what an invoke raises are their own behaviour, tested in their
;;; namespaces.

(tests
 "a step that enters nothing: its ctx, one step from the event sent, no invoke"
 (with-redefs [step/step (spy/stub {:ctx {:_state :A :count 2} :entered nil})
               invoke/invoke-event (spy/spy)]
   (transition {:states {:A {}}} {:_state :A} [:GO {:p 1}] {:o 1})
   := {:_state :A :count 2}
   (spy/called-once-with? step/step {:machine {:states {:A {}}}
                                     :ctx {:_state :A}
                                     :event [:GO {:p 1}]
                                     :opts {:o 1}})
   := true
   (spy/not-called? invoke/invoke-event) := true))

(tests
 "a step that enters a state without an :invoke: its ctx, no invoke"
 (with-redefs [step/step (spy/stub {:ctx {:_state :B} :entered :B})
               invoke/invoke-event (spy/spy)]
   (transition {:states {:A {} :B {}}} {:_state :A} [:GO {}] {})
   := {:_state :B}
   (spy/not-called? invoke/invoke-event) := true))

(tests
 "a step that stays in a state with an :invoke: the invoke does not run"
 (with-redefs [step/step (spy/stub {:ctx {:_state :B :touched true} :entered nil})
               invoke/invoke-event (spy/spy)]
   (transition {:states {:B {:invoke {:src :s}}}} {:_state :B} [:TOUCH {}] {})
   := {:_state :B :touched true}
   (spy/not-called? invoke/invoke-event) := true))

(tests
 "a step that enters a state with an :invoke: it runs on the ctx without the state
  key, and the event it raises is the next step — until a step
  enters no invoking state"
 ;; each step's result, by the event it is given
 (with-redefs [step/step (spy/mock (comp {[:GO {}]          {:ctx {:_state :B :a 1} :entered :B}
                                          [:on-done {:v 1}] {:ctx {:_state :C :a 1 :v 1} :entered :C}}
                                         :event))
               invoke/invoke-event (spy/stub [:on-done {:v 1}])]
   (transition {:states {:A {} :B {:invoke {:src :s}} :C {}}} {:_state :A} [:GO {}] {:o 1})
   := {:_state :C :a 1 :v 1}
   (spy/called-once-with? invoke/invoke-event {:src :s} {:a 1} {:o 1}) := true
   (spy/calls step/step)
   := [[{:machine {:states {:A {} :B {:invoke {:src :s}} :C {}}}
         :ctx {:_state :A}
         :event [:GO {}]
         :opts {:o 1}}]
       [{:machine {:states {:A {} :B {:invoke {:src :s}} :C {}}}
         :ctx {:_state :B :a 1}
         :event [:on-done {:v 1}]
         :opts {:o 1}}]]))

(tests
 "no opts given: {}"
 (with-redefs [step/step (spy/stub {:ctx {:_state :B} :entered nil})]
   (transition {:states {}} {:_state :A} [:GO {}])
   := {:_state :B}
   (spy/called-once-with? step/step {:machine {:states {}}
                                     :ctx {:_state :A}
                                     :event [:GO {}]
                                     :opts {}})
   := true))
