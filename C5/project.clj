(defproject c5 "0.1.0-SNAPSHOT"
  :dependencies [[org.clojure/clojure "1.12.6"]]
  :main ^:skip-aot c5.core
  :target-path "target/%s"
  :profiles {:uberjar {:aot :all
                       :jvm-opts ["-Dclojure.compiler.direct-linking=true"]}})
