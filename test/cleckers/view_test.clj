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
        (is (= [{:event :square-pressed :cell cell} {:event :pointer-released :cell cell}]
               (vec @(:queue session))))))))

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
        controls (vec (harness/clickables session))]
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
           (vec (remove #(= :pointer-released (:event %)) @(:queue session)))))
    (testing "a click on a control is not a release over a square"
      (is (= #{nil} (set (map :cell (filter #(= :pointer-released (:event %)) @(:queue session)))))))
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

(deftest dragging-a-piece
  (testing "press on a piece, move, let go on a square: which squares, in both orientations"
    (doseq [[label state from to] [["Dark at the bottom" (fresh logic/default-prefs) 40 33]
                                   ["Light at the bottom" (assoc (fresh as-light) :thinking? false) 17 26]]]
      (testing label
        (let [session (harness/session state 720 860)]
          (harness/drag-cell! session from to)
          (is (= [{:event :square-pressed :cell from} {:event :pointer-released :cell to}]
                 (vec @(:queue session))))))))
  (testing "the move is made at once, with no slide"
    (let [session (harness/session (fresh logic/default-prefs) 720 860)]
      (harness/drag-cell! session 40 33)
      (let [[pressed released] (vec @(:queue session))
            [carrying _] (logic/step @(:*state session) pressed)
            [dropped effects] (logic/step carrying released)]
        (is (= {:piece :d :cell 40} (logic/carried carrying)))
        (is (nil? (:anim dropped)))
        (is (= :d (get-in dropped [:pos :board 33])))
        (is (= 1 (count (filter #(= :search (first %)) effects)))))))
  (testing "the drag signal says how far the mouse has moved, in points"
    (let [session (harness/session (fresh logic/default-prefs) 720 860)
          _ (harness/draw! session)
          [x0 y0] (harness/cell-point session 40)
          [x1 y1] (harness/cell-point session 33)]
      (harness/press! session x0 y0)
      (is (= {:dx 0 :dy 0} @(:*drag (:signals session))))
      (harness/move! session x1 y1)
      (let [{:keys [dx dy]} @(:*drag (:signals session))]
        (is (< (abs (- dx (/ (- x1 x0) harness/scale))) 1.0))
        (is (< (abs (- dy (/ (- y1 y0) harness/scale))) 1.0)))
      (harness/release! session x1 y1)))
  (testing "let go off the board: no square"
    (let [session (harness/session (fresh logic/default-prefs) 720 860)]
      (harness/drag-cell! session 40 [6 6])
      (is (= [{:event :square-pressed :cell 40} {:event :pointer-released :cell nil}]
             (vec @(:queue session))))
      (is (= 40 (:selected (harness/run-until-idle! session))) "the piece goes back, still in hand")))
  (testing "let go over a control: no square, and no click on the control"
    (let [session (harness/session (fresh logic/default-prefs) 720 860)
          _ (harness/draw! session)
          b (:bounds (first (harness/clickables session)))]
      (harness/drag-cell! session 40 [(+ (:x b) 10.0) (+ (:y b) 10.0)])
      (is (= [{:event :square-pressed :cell 40} {:event :pointer-released :cell nil}]
             (vec @(:queue session))))))
  (testing "a carried piece draws"
    (let [state (first (logic/step (fresh logic/default-prefs) {:event :square-pressed :cell 40}))]
      (harness/draw! (harness/session state 720 860 {:drag [30 -60]}))))
  (is (= [] @harness/errors)))

(deftest a-game-played-by-clicking
  (testing "as Dark against level 1"
    (let [{:keys [result turns]} (play/clicked-game {:level 1 :seed 3})]
      (is (some? result))
      (is (pos? turns))))
  (testing "as Light against level 2: the computer moves first"
    (let [{:keys [result]} (play/clicked-game {:level 2 :side :light :seed 4})]
      (is (some? result))))
  (is (= [] @harness/errors)))

(deftest a-game-played-by-dragging
  (testing "as Dark against level 1"
    (let [{:keys [result turns]} (play/clicked-game {:level 1 :seed 6 :drag? true})]
      (is (some? result))
      (is (pos? turns))))
  (testing "as Light against level 2"
    (let [{:keys [result]} (play/clicked-game {:level 2 :side :light :seed 7 :drag? true})]
      (is (some? result))))
  (is (= [] @harness/errors)))

(deftest the-computer-against-itself
  (let [{:keys [result plies]} (play/computer-game {:level 2 :seed 5})]
    (is (some? result))
    (is (pos? plies))))
