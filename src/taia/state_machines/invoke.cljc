(ns taia.state-machines.invoke
  "An invoke turns its :src into an event for the state that holds it:
  [:on-done result], or [:on-error ex-data] when :src throws an ex-info.
  `transition` runs it when a step enters the state, and steps again with that
  event, handled from the invoke's :on-done / :on-error like any other event."
  (:require
   [hyperfiddle.rcf :refer [tests]]
   [spy.core :as spy]))

(defn invoke-event
  "Runs the invoke's :src (or the :trace-fn in `opts` in its place, called with
  the invoke's :id, :src and `ctx`) on `ctx` and returns the event it raises."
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

;;; Tests — invoke-event

(tests
 ":src returns: :on-done with its result; :src gets the ctx"
 (invoke-event {:src (fn [ctx] {:got (:a ctx)})}
               {:a 1}
               {})
 := [:on-done {:got 1}]

 ":src throws an ex-info: :on-error with its ex-data"
 (invoke-event {:src (fn [_] (throw (ex-info "down" {:reason :timeout})))}
               {}
               {})
 := [:on-error {:reason :timeout}]

 "any other exception is not an outcome: it propagates"
 (try
   (invoke-event {:src (fn [_] (throw (#?(:clj Exception. :cljs js/Error.) "boom")))}
                 {}
                 {})
   (catch #?(:clj Exception :cljs :default) e
     (ex-message e)))
 := "boom")

(tests
 ":trace-fn runs in place of :src, with the invoke's :id, :src and the ctx"
 ;; defs because identity matters: the spy is asserted with this very src
 (def ^:private src (fn [_] {:real true}))
 (def ^:private trace (spy/stub {:traced true}))
 (invoke-event {:id :save :src src}
               {:a 1}
               {:trace-fn trace})
 := [:on-done {:traced true}]
 (spy/called-once-with? trace :save src {:a 1}) := true)

(tests
 ":trace-fn: an invoke with no :id is traced as :unknown"
 (def ^:private src (fn [_] {}))
 (def ^:private trace (spy/stub {}))
 (invoke-event {:src src}
               {}
               {:trace-fn trace})
 := [:on-done {}]
 (spy/called-once-with? trace :unknown src {}) := true

 ":trace-fn throwing an ex-info is the invoke's :on-error"
 (invoke-event {:src (fn [_] {})}
               {}
               {:trace-fn (fn [_ _ _] (throw (ex-info "mocked" {:reason :mock})))})
 := [:on-error {:reason :mock}])
