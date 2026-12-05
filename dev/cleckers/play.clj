(ns cleckers.play
  "Whole games with no window, through the real logic and the real search.

    clojure -Srepro -M:dev -m cleckers.play          a clicked game, then the soak

  `clicked-game` plays the human by clicking squares in the real component
  tree; `computer-game` lets the computer play both sides."
  (:require [cleckers.harness :as harness]
            [cleckers.logic :as logic]
            [cleckers.rules :as r])
  (:import [java.util Random]))

(def ^:private rules r/american)

(defn- result [session]
  (r/result rules (:pos @(:*state session))))

(defn- human-turn!
  "Plays one random legal move for the human: by clicking the piece and
  then each landing square, or, with `drag?`, by dragging it from square to
  square. The computer's reply runs before this returns."
  [session ^Random rng drag?]
  (let [moves (r/legal-moves rules (:pos @(:*state session)))
        {:keys [from path]} (nth moves (.nextInt rng (count moves)))]
    (if drag?
      (doseq [[a b] (map vector (cons from path) path)]
        (harness/drag-cell! session a b)
        (harness/run-until-idle! session))
      (do
        (harness/click-cell! session from)
        (harness/run-until-idle! session)
        (doseq [cell path]
          (harness/click-cell! session cell)
          (harness/run-until-idle! session))))))

(defn clicked-game
  "A game with the human's moves clicked, or dragged with :drag?. opts:
  :level, :side (the human's), :seed, :max-turns, :max-budget-ms, :drag?.
  Returns {:result :turns}."
  [{:keys [level side seed max-turns max-budget-ms drag?]
    :or {level 1 side :dark seed 1 max-turns 300}}]
  (let [players (if (= side :light)
                  {:dark :computer :light :human}
                  {:dark :human :light :computer})
        [state effects] (logic/init {:players players :level level :show-moves? true})
        session (harness/session state 720 860 {:seed seed :max-budget-ms max-budget-ms})
        rng (Random. seed)]
    (harness/start! session effects)
    (loop [turns 0]
      (if (or (result session) (>= turns max-turns))
        {:result (result session) :turns turns}
        (do (human-turn! session rng drag?)
            (recur (inc turns)))))))

(defn computer-game
  "The computer against itself at `level`. Returns {:result :plies}."
  [{:keys [level seed max-budget-ms] :or {level 1 seed 1 max-budget-ms 100}}]
  (let [[state _] (logic/init {:players {:dark :human :light :computer}
                               :level level :show-moves? true})
        [state effects] (logic/step (assoc state :players {:dark :computer :light :computer})
                                    {:event :new-game})
        session (harness/session state 720 860 {:seed seed :max-budget-ms max-budget-ms})
        plies (atom 0)]
    (add-watch (:*state session) ::plies
               (fn [_ _ old new] (when (not= (:pos old) (:pos new)) (swap! plies inc))))
    (harness/start! session effects)
    {:result (result session) :plies @plies}))

(defn -main [& _]
  (println "clicked, level 1:" (clicked-game {:level 1 :seed 1}))
  (println "clicked, level 3, as Light:" (clicked-game {:level 3 :side :light :seed 2}))
  (println "dragged, level 2:" (clicked-game {:level 2 :seed 3 :drag? true}))
  (println "dragged, level 3, as Light:" (clicked-game {:level 3 :side :light :seed 4 :drag? true}))
  (doseq [level [1 2 3 4 5] seed [1 2 3 4]]
    (println "computer against itself, level" level "seed" seed
             (computer-game {:level level :seed seed})))
  (println "errors logged by Humble UI:" (count @harness/errors))
  (shutdown-agents))
