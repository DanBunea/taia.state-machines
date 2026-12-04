(ns build
  "Build the taia.state-machines library jar.

   clojure -T:build jar              ; target/taia.state-machines-<version>.jar
   clojure -T:build install          ; + install into ~/.m2
   clojure -T:build deploy           ; + deploy to Clojars (CLOJARS_USERNAME / CLOJARS_PASSWORD)
   Pass :version \"x.y.z\" to override the git-count-based version."
  (:require
   [clojure.tools.build.api :as b]
   [deps-deploy.deps-deploy :as dd]))

(def lib 'io.github.danbunea/taia.state-machines)
(def scm-url "https://github.com/DanBunea/taia.state-machines")
(def class-dir "target/classes")

(defn- version [opts]
  (or (some-> (:version opts) str)
      (format "0.2.%s" (or (try (b/git-count-revs nil) (catch Exception _ nil)) "0"))))

(defn- jar-file [v] (format "target/%s-%s.jar" (name lib) v))

(defn- basis [] (b/create-basis {:project "deps.edn"}))

(defn clean [_] (b/delete {:path "target"}))

(defn jar [opts]
  (let [v     (version opts)
        basis (basis)
        jar   (jar-file v)]
    (clean nil)
    (b/write-pom {:class-dir class-dir
                  :lib lib
                  :version v
                  :basis basis
                  :src-dirs ["src"]
                  :scm {:url scm-url
                        :connection (str "scm:git:" scm-url ".git")
                        :developerConnection "scm:git:git@github.com:DanBunea/taia.state-machines.git"
                        :tag (str "v" v)}
                  :pom-data [[:description "Hierarchical state machines as Clojure data: nested states, guards, actions and invokes, run by one transition function or as a core.async flow. XState-style, extracted from taia.ds."]
                             [:url scm-url]
                             [:licenses
                              [:license
                               [:name "Eclipse Public License 2.0"]
                               [:url "https://www.eclipse.org/legal/epl-2.0/"]]]]})
    (b/copy-dir {:src-dirs ["src"] :target-dir class-dir})
    (b/jar {:class-dir class-dir :jar-file jar})
    (println "Built" jar)
    (assoc opts :version v :jar-file jar)))

(defn install [opts]
  (let [{:keys [version jar-file]} (jar opts)]
    (b/install {:basis (basis) :lib lib :version version :jar-file jar-file :class-dir class-dir})
    (println "Installed" lib version "into ~/.m2")))

(defn deploy [opts]
  (let [{:keys [jar-file]} (jar opts)]
    (dd/deploy {:installer :remote
                :artifact (b/resolve-path jar-file)
                :pom-file (b/pom-path {:class-dir class-dir :lib lib})})))
