(ns cleckers.view-test
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [cleckers.harness :as harness]
            [cleckers.logic :as logic]
            [cleckers.play :as play]
            [cleckers.shots :as shots]
            [cleckers.view :as view]))

(use-fixtures :each (fn [f] (reset! harness/errors []) (f)))

(defn- fresh [prefs] (first (logic/init prefs)))

(def as-light {:players {:dark :computer :light :human} :level 3 :show-moves? true})

(deftest every-scene-draws
  (doseq [[name [state w h opts]] (shots/scenes)]
    (testing name
      (harness/draw! (harness/session state w h (or opts {})))
      (is (= [] @harness/errors)))))

(deftest a-click-on-a-square-says-which-cell
  (doseq [[label state] [["Dark at the bottom" (fresh logic/default-prefs)]
                         ["Light at the bottom" (assoc (fresh as-light) :thinking? false)]]
          cell [0 7 28 40 56 63]]
    (testing (str label ", cell " cell)
      (let [session (harness/session state 720 860)]
        (harness/click-cell! session cell)
        (is (= [{:event :square-clicked :cell cell}] (vec @(:queue session))))))))

(deftest the-board-is-square-and-turns-round
  (doseq [[w h] [[720 860] [200 200] [1200 400] [420 1000]]]
    (let [session (harness/session (fresh logic/default-prefs) w h)
          _ (harness/draw! session)
          {:keys [width height]} (harness/board-bounds session)]
      (is (= width height) (str w " by " h))
      (is (pos? width))))
  (testing "cell 0 is top left for Dark and bottom right for Light"
    (let [dark (harness/session (fresh logic/default-prefs) 720 860)
          light (harness/session (assoc (fresh as-light) :thinking? false) 720 860)]
      (harness/draw! dark)
      (harness/draw! light)
      (is (< (first (harness/cell-point dark 0)) (first (harness/cell-point dark 63))))
      (is (> (first (harness/cell-point light 0)) (first (harness/cell-point light 63))))
      (is (> (second (harness/cell-point light 0)) (second (harness/cell-point light 63)))))))

(deftest the-controls-dispatch
  (let [session (harness/session (fresh logic/default-prefs) 720 860)
        _ (harness/draw! session)
        controls (vec (drop 64 (harness/clickables session)))]
    (is (= 11 (count controls)) "New Game, Undo, five levels, two sides, On and Off")
    (doseq [node controls]
      (harness/click-node! session node))
    (is (= [{:event :new-game}
            {:event :undo}
            {:event :set-level :level 1}
            {:event :set-level :level 2}
            {:event :set-level :level 3}
            {:event :set-level :level 4}
            {:event :set-level :level 5}
            {:event :set-side :side :dark}
            {:event :set-side :side :light}
            ;; On is already on, so only Off says anything.
            {:event :toggle-show-moves}]
           (vec @(:queue session))))
    (is (= [] @harness/errors))))

(deftest keys
  (is (= {:event :new-game} (view/key->event {:key :n :modifiers #{}})))
  (is (= {:event :new-game} (view/key->event {:key :n :modifiers #{:mac-command}})))
  (is (= {:event :undo} (view/key->event {:key :u :modifiers #{}})))
  (is (= {:event :undo} (view/key->event {:key :z :modifiers #{:mac-command}})))
  (is (= {:event :toggle-show-moves} (view/key->event {:key :m :modifiers #{}})))
  (is (nil? (view/key->event {:key :z :modifiers #{}})))
  (is (nil? (view/key->event {:key :q :modifiers #{:mac-command}})))
  (is (nil? (view/key->event {:key :u :modifiers #{:mac-option}})))
  (testing "a key press reaches dispatch through the tree"
    (let [session (harness/session (fresh logic/default-prefs) 720 860)]
      (harness/draw! session)
      (harness/event! session {:event :key :key :u :pressed? true :modifiers #{}})
      (harness/event! session {:event :key :key :u :pressed? false :modifiers #{}})
      (is (= [{:event :undo}] (vec @(:queue session)))))))

(deftest a-game-played-by-clicking
  (testing "as Dark against level 1"
    (let [{:keys [result turns]} (play/clicked-game {:level 1 :seed 3})]
      (is (some? result))
      (is (pos? turns))))
  (testing "as Light against level 2: the computer moves first"
    (let [{:keys [result]} (play/clicked-game {:level 2 :side :light :seed 4})]
      (is (some? result))))
  (is (= [] @harness/errors)))

(deftest the-computer-against-itself
  (let [{:keys [result plies]} (play/computer-game {:level 2 :seed 5})]
    (is (some? result))
    (is (pos? plies))))
