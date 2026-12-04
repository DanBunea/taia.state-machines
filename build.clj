(ns build
  "Build the taia.state-machines library jar.

   clojure -T:build jar              ; target/taia.state-machines-<version>.jar
   clojure -T:build install          ; + install into ~/.m2
   clojure -T:build deploy           ; + deploy to Clojars (CLOJARS_USERNAME / CLOJARS_PASSWORD)

   The version is `version`, below: bump it for a release. `deploy` refuses
   one the README does not pin, the CHANGELOG has no heading for, or that is
   not tagged v<version> on HEAD of a clean tree (cljdoc reads the docs from
   that tag). Pass :version \"x.y.z\" to build another one locally."
  (:require
   [clojure.string :as str]
   [clojure.tools.build.api :as b]
   [deps-deploy.deps-deploy :as dd]))

(def lib 'io.github.danbunea/taia.state-machines)
(def scm-url "https://github.com/DanBunea/taia.state-machines")
(def class-dir "target/classes")

(def version
  "The version `jar`, `install` and `deploy` build."
  "0.2.7")

(defn- version-of [opts] (or (some-> (:version opts) str) version))

(defn- git [& args]
  (try (b/git-process {:git-args (vec args)}) (catch Exception _ nil)))

(defn- release-problems
  "Why `v` cannot be deployed from here: [] when it can."
  [v]
  (let [tagged (git "rev-parse" "-q" "--verify" (str "refs/tags/v" v "^{commit}"))]
    (cond-> []
      (not (str/includes? (slurp "README.md") (str "{:mvn/version \"" v "\"}")))
      (conj (str "README.md does not pin " v))

      (not (re-find (re-pattern (str "(?m)^## " (java.util.regex.Pattern/quote v) "(\\s|$)")) (slurp "CHANGELOG.md")))
      (conj (str "CHANGELOG.md has no \"## " v "\" heading"))

      (seq (git "status" "--porcelain"))
      (conj "the working tree has uncommitted changes")

      (not (and tagged (= tagged (git "rev-parse" "HEAD"))))
      (conj (str "HEAD is not tagged v" v " (git tag v" v " && git push origin v" v ")")))))

(defn- jar-file [v] (format "target/%s-%s.jar" (name lib) v))

(defn- basis [] (b/create-basis {:project "deps.edn"}))

(defn clean [_] (b/delete {:path "target"}))

(defn jar [opts]
  (let [v     (version-of opts)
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
  (let [v (version-of opts)]
    (when-let [problems (seq (release-problems v))]
      (throw (ex-info (str "Not deploying " v ":\n  - " (str/join "\n  - " problems)) {:version v}))))
  (let [{:keys [jar-file]} (jar opts)]
    (dd/deploy {:installer :remote
                :artifact (b/resolve-path jar-file)
                :pom-file (b/pom-path {:class-dir class-dir :lib lib})})))
