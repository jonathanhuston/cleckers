(ns cleckers.dev
  "The dev loop: the real window, a socket REPL, and (cleckers.dev/reload).

  clojure -Srepro -M:dev -m cleckers.dev --port 5555"
  (:require [clj-reload.core :as reload]
            [clojure.core.server :as server]))

(reload/init {:dirs ["src" "dev" "test"] :no-reload '#{cleckers.dev}})

(defonce *paints (atom 0))

(defn reload
  "Reloads every changed namespace; the open window redraws."
  []
  (reload/reload))

(defn -main [& args]
  (let [opts (apply array-map args)
        port (some-> (get opts "--port") parse-long)]
    ((requiring-resolve 'cleckers.main/start!)
     {:on-paint (fn [_ _] (swap! *paints inc))})
    (when port
      (server/start-server {:name "dev" :port port :accept 'clojure.core.server/repl})
      (println "Socket REPL on port" port))))
