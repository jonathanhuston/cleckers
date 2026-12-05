(ns cleckers.logic-test
  (:require [clojure.test :refer [deftest is testing]]
            [cleckers.boards :as boards]
            [cleckers.logic :as logic]
            [cleckers.rules :as r]))

(def rules r/american)
(def empty-row ". . . . . . . .")

(defn- fresh [] (first (logic/init logic/default-prefs)))

(defn- with-position [s rows to-move]
  (assoc s :pos (boards/position rows to-move)))

(defn- click [s cell]
  (first (logic/step s {:event :square-clicked :cell cell})))

(defn- settle
  "Finishes the hop in progress, and any the computer runs after it;
  [state effects]."
  [s]
  (loop [s s effects []]
    (if-let [anim (:anim s)]
      (let [[s fx] (logic/step s {:event :anim-done :anim-id (:id anim)})]
        (recur s (into effects fx)))
      [s effects])))

(defn- searches [effects] (filter #(= :search (first %)) effects))

(defn- reply
  "The computer answers with `move`; the state once its hops have run."
  [s move]
  (let [[s _] (logic/step s {:event :search-done :move move
                             :search-id (:search-id s) :game-id (:game-id s)})]
    (first (settle s))))

(defn- square [s cell] (nth (logic/squares s) cell))

(defn- flagged [s flag]
  (set (map :cell (filter flag (logic/squares s)))))

(def two-captures
  [empty-row
   ". . l . . . . ."
   ". . . l . . . ."
   empty-row
   ". l . . . l . ."
   "d . . . . . d ."
   empty-row empty-row])

(deftest starting
  (let [[s effects] (logic/init logic/default-prefs)]
    (is (= [] effects))
    (is (= (r/start rules) (:pos s)))
    (is (= :dark (logic/bottom-side s)))
    (is (= {:text "Your move" :dark 12 :light 12} (logic/status s)))
    (is (= logic/default-prefs (logic/prefs s)))
    (is (= 64 (count (logic/squares s))))
    (is (= (range 64) (map :cell (logic/squares s))))
    (is (= :d (:piece (square s 40))))
    (is (:playing? (square s 40)))
    (is (not (:playing? (square s 0))))))

(deftest select-and-move
  (let [s (click (fresh) 40)]
    (is (= 40 (:selected s)))
    (is (= #{40} (flagged s :selected?)))
    (is (= #{33} (flagged s :target?)))
    (let [[moving effects] (logic/step s {:event :square-clicked :cell 33})
          anim (:anim moving)]
      (is (= {:from 40 :path [33] :captures []} (:move anim)))
      (is (= 0 (:hop anim)))
      (is (= [[:after logic/hop-ms {:event :anim-done :anim-id (:id anim)}]] effects))
      (is (= {:piece :d :from 40 :to 33 :captured nil :id (:id anim) :ms logic/hop-ms}
             (logic/motion moving)))
      (is (= #{40} (flagged moving :moving?)))
      (is (= (r/start rules) (:pos moving)) "not played until the slide is over")
      (let [[done effects] (settle moving)]
        (is (= :d (get-in done [:pos :board 33])))
        (is (nil? (get-in done [:pos :board 40])))
        (is (= :light (get-in done [:pos :to-move])))
        (is (:thinking? done))
        (is (nil? (:selected done)))
        (is (nil? (logic/motion done)))
        (is (= "Thinking…" (:text (logic/status done))))
        (is (= [[:search {:rules-id :american :pos (:pos done)
                          :max-depth 5 :budget-ms 1000 :min-ms logic/think-ms
                          :search-id (:search-id done) :game-id (:game-id done)}]]
               (searches effects)))))))

(deftest deselect
  (is (nil? (:selected (-> (fresh) (click 40) (click 40)))))
  (is (nil? (:selected (-> (fresh) (click 40) (click 20)))))
  (testing "a piece with no move cannot be selected"
    (is (nil? (:selected (click (fresh) 56)))))
  (testing "nor an enemy piece, nor an empty square"
    (is (nil? (:selected (click (fresh) 17))))
    (is (nil? (:selected (click (fresh) 33))))))

(deftest reselect-another-piece
  (is (= 42 (:selected (-> (fresh) (click 40) (click 42))))))

(deftest only-capturing-pieces-selectable
  (let [s (with-position (fresh)
            [empty-row empty-row empty-row empty-row
             ". . . l . . . ."
             ". . d . . . d ."
             empty-row empty-row] :dark)]
    (is (= "You must capture" (:text (logic/status s))))
    (is (= #{42} (flagged s :must-capture?)))
    (is (nil? (:selected (click s 46))))
    (is (= 42 (:selected (click s 42))))
    (is (= #{28} (flagged (click s 42) :target?)))))

(deftest multiple-jump-hop-by-hop
  (let [s (with-position (fresh) two-captures :dark)
        start-pos (:pos s)
        s (click s 40)]
    (is (= #{26} (flagged s :target?)))
    (let [hopping (click s 26)]
      (is (= {:piece :d :from 40 :to 26 :captured 33}
             (select-keys (logic/motion hopping) [:piece :from :to :captured])))
      (let [[s effects] (logic/step hopping {:event :anim-done :anim-id (:id (:anim hopping))})]
        (is (= [] effects))
        (is (nil? (:anim s)))
        (is (= start-pos (:pos s)) "the move is not played until its last hop")
        (is (= [26] (:hops s)))
        (is (= "Keep jumping" (:text (logic/status s))))
        (testing "the board between hops comes from the rules"
          (is (= :d (:piece (square s 26))))
          (is (nil? (:piece (square s 40))))
          (is (nil? (:piece (square s 33))))
          (is (= :l (:piece (square s 19))))
          (is (= {:text "Keep jumping" :dark 2 :light 3} (logic/status s))))
        (is (= #{26} (flagged s :selected?)))
        (is (= #{12} (flagged s :target?)))
        (is (= #{} (flagged s :must-capture?)))
        (testing "nothing else can be selected, and the piece cannot be put down"
          (is (= s (click s 46)))
          (is (= s (click s 26)))
          (is (= s (click s 28))))
        (let [last-hop (click s 12)]
          (is (= {:piece :d :from 26 :to 12 :captured 19}
                 (select-keys (logic/motion last-hop) [:piece :from :to :captured])))
          (let [[done effects] (settle last-hop)]
            (is (= :d (get-in done [:pos :board 12])))
            (is (= 2 (count (filter #{:l} (get-in done [:pos :board])))))
            (is (= [] (:hops done)))
            (is (= 1 (count (searches effects))))))))))

(deftest computer-replies
  (let [[s _] (settle (-> (fresh) (click 40) (click 33)))
        move (first (r/legal-moves rules (:pos s)))
        [answered effects] (logic/step s {:event :search-done :move move
                                          :search-id (:search-id s) :game-id (:game-id s)})]
    (is (not (:thinking? answered)))
    (is (= move (:move (:anim answered))))
    (is (= [[:after logic/hop-ms {:event :anim-done :anim-id (:id (:anim answered))}]] effects))
    (let [[done effects] (settle answered)]
      (is (= [] (searches effects)))
      (is (= :dark (get-in done [:pos :to-move])))
      (is (= move (:last-move done)))
      (is (= #{(:from move) (peek (:path move))} (flagged done :last-move?)))
      (is (= 1 (count (:history done))))
      (is (= "Your move" (:text (logic/status done))))
      (testing "the marks go as soon as the human picks up a piece, and stay gone"
        (let [picked (click done 42)
              put-down (click picked 42)]
          (is (= 42 (:selected picked)))
          (is (= #{} (flagged picked :last-move?)))
          (is (nil? (:selected put-down)))
          (is (= #{} (flagged put-down :last-move?)))))
      (testing "a click that picks nothing up leaves the marks"
        (is (= #{(:from move) (peek (:path move))}
               (flagged (click done 20) :last-move?))))
      (testing "with Show Moves off the computer's move is not marked at all"
        (let [[off _] (logic/step done {:event :toggle-show-moves})
              [on _] (logic/step off {:event :toggle-show-moves})]
          (is (= #{} (flagged off :last-move?)))
          (is (= #{(:from move) (peek (:path move))} (flagged on :last-move?)))))
      (testing "the marks go when the human moves again"
        (let [[moved _] (settle (-> done (click 42) (click 35)))]
          (is (nil? (:last-move moved))))))))

(deftest computer-multiple-jump-runs-by-itself
  (let [s (-> (fresh)
              (assoc :players {:dark :computer :light :human})
              (with-position two-captures :dark)
              (assoc :thinking? true))
        move {:from 40 :path [26 12] :captures [33 19]}
        [s effects] (logic/step s {:event :search-done :move move
                                   :search-id (:search-id s) :game-id (:game-id s)})]
    (is (= 0 (:hop (:anim s))))
    (is (= 1 (count effects)))
    (let [[s effects] (logic/step s {:event :anim-done :anim-id (:id (:anim s))})]
      (is (= 1 (:hop (:anim s))))
      (is (= [[:after logic/hop-ms {:event :anim-done :anim-id (:id (:anim s))}]] effects))
      (is (= {:piece :d :from 26 :to 12 :captured 19}
             (select-keys (logic/motion s) [:piece :from :to :captured])))
      (let [[s _] (logic/step s {:event :anim-done :anim-id (:id (:anim s))})]
        (is (nil? (:anim s)))
        (is (= :d (get-in s [:pos :board 12])))
        (is (= :light (get-in s [:pos :to-move])))))))

(deftest clicks-at-the-wrong-time
  (testing "while the computer thinks"
    (let [[s _] (settle (-> (fresh) (click 40) (click 33)))]
      (is (= [s []] (logic/step s {:event :square-clicked :cell 42})))
      (is (= [s []] (logic/step s {:event :square-clicked :cell 17})))))
  (testing "while a piece slides"
    (let [s (-> (fresh) (click 40) (click 33))]
      (is (= [s []] (logic/step s {:event :square-clicked :cell 42})))
      (is (= [s []] (logic/step s {:event :square-clicked :cell 33})))))
  (testing "after the game is over"
    (let [s (with-position (fresh)
              [". . . . . . . L" empty-row empty-row empty-row
               empty-row empty-row empty-row "D . . . . . . ."] :dark)
          s (assoc-in s [:pos :quiet] 80)]
      (is (= [s []] (logic/step s {:event :square-clicked :cell 56})))))
  (testing "a search answer nobody asked for"
    (let [s (fresh)]
      (is (= [s []] (logic/step s {:event :search-done
                                   :move (first (r/legal-moves rules (:pos s)))
                                   :search-id (:search-id s) :game-id (:game-id s)}))))))

(deftest stale-replies-dropped
  (let [[thinking _] (settle (-> (fresh) (click 40) (click 33)))
        old-answer {:event :search-done
                    :move (first (r/legal-moves rules (:pos thinking)))
                    :search-id (:search-id thinking) :game-id (:game-id thinking)}]
    (testing "a search answer after undo"
      (let [[undone _] (logic/step thinking {:event :undo})]
        (is (= [undone []] (logic/step undone old-answer)))))
    (testing "a search answer after a new game"
      (let [[new _] (logic/step thinking {:event :new-game})]
        (is (= [new []] (logic/step new old-answer)))))
    (testing "an illegal move from the search is dropped"
      (let [[s effects] (logic/step thinking (assoc old-answer :move {:from 0 :path [9] :captures []}))]
        (is (nil? (:anim s)))
        (is (= [] effects)))))
  (testing "a slide finishing after a new game or an undo"
    (let [sliding (-> (fresh) (click 40) (click 33))
          old-done {:event :anim-done :anim-id (:id (:anim sliding))}
          [new _] (logic/step sliding {:event :new-game})
          [undone _] (logic/step sliding {:event :undo})]
      (is (= [new []] (logic/step new old-done)))
      (is (= [undone []] (logic/step undone old-done))))))

(deftest stale-replies-dropped-by-id
  ;; In each case the late reply arrives while a newer search or slide is
  ;; out, so only the ids can tell it is stale.
  (testing "an old search answers after New Game has started another"
    (let [[old _] (logic/init {:players {:dark :computer :light :human} :level 3 :show-moves? true})
          [new effects] (logic/step old {:event :new-game})
          move (first (r/legal-moves rules (:pos new)))]
      (is (:thinking? new))
      (is (= 1 (count (searches effects))))
      (is (= [new []] (logic/step new {:event :search-done :move move
                                       :search-id (:search-id old) :game-id (:game-id old)})))
      (is (= [new []] (logic/step new {:event :search-done :move move
                                       :search-id (:search-id new) :game-id (:game-id old)})))
      (is (= [new []] (logic/step new {:event :search-done :move move
                                       :search-id (:search-id old) :game-id (:game-id new)})))
      (is (some? (:anim (first (logic/step new {:event :search-done :move move
                                                :search-id (:search-id new)
                                                :game-id (:game-id new)})))))))
  (testing "an old search answers after undo and another move"
    (let [[first-think _] (settle (-> (fresh) (click 40) (click 33)))
          [undone _] (logic/step first-think {:event :undo})
          [second-think _] (settle (-> undone (click 42) (click 35)))
          move (first (r/legal-moves rules (:pos second-think)))]
      (is (:thinking? second-think))
      (is (= [second-think []]
             (logic/step second-think {:event :search-done :move move
                                       :search-id (:search-id first-think)
                                       :game-id (:game-id first-think)})))))
  (testing "an old slide finishes while a new one is under way"
    (let [first-slide (-> (fresh) (click 40) (click 33))
          [undone _] (logic/step first-slide {:event :undo})
          second-slide (-> undone (click 42) (click 35))]
      (is (some? (:anim second-slide)))
      (is (not= (:id (:anim first-slide)) (:id (:anim second-slide))))
      (is (= [second-slide []]
             (logic/step second-slide {:event :anim-done :anim-id (:id (:anim first-slide))}))))))

(deftest undo
  (testing "nothing to undo"
    (let [s (fresh)]
      (is (= [s []] (logic/step s {:event :undo})))))
  (testing "a full turn"
    (let [[s _] (settle (-> (fresh) (click 40) (click 33)))
          s (reply s (first (r/legal-moves rules (:pos s))))
          [undone effects] (logic/step s {:event :undo})]
      (is (= (r/start rules) (:pos undone)))
      (is (= [] (:history undone)))
      (is (nil? (:last-move undone)))
      (is (= [] effects))
      (is (= "Your move" (:text (logic/status undone))))))
  (testing "repeated, back to the start"
    (let [turn (fn [s from to]
                 (let [[s _] (settle (-> s (click from) (click to)))]
                   (reply s (first (r/legal-moves rules (:pos s))))))
          s (-> (fresh) (turn 40 33) (turn 42 35))
          [once _] (logic/step s {:event :undo})
          [twice _] (logic/step once {:event :undo})]
      (is (= 2 (count (:history s))))
      (is (= 1 (count (:history once))))
      (is (some? (:last-move once)))
      (is (= 2 (count (flagged once :last-move?))) "the computer's earlier move is marked again")
      (let [movable (:from (first (r/legal-moves rules (:pos s))))]
        (is (= #{} (flagged (click s movable) :last-move?))))
      (is (= (r/start rules) (:pos twice)))))
  (testing "while the computer thinks: its search is cancelled and the move comes back"
    (let [[s _] (settle (-> (fresh) (click 40) (click 33)))
          [undone effects] (logic/step s {:event :undo})]
      (is (= [[:cancel-search]] effects))
      (is (not (:thinking? undone)))
      (is (= (r/start rules) (:pos undone)))
      (is (not= (:search-id s) (:search-id undone)))))
  (testing "in the middle of a multiple jump: back to the start of that move"
    (let [s (with-position (fresh) two-captures :dark)
          [mid _] (settle (-> s (click 40) (click 26)))
          [undone effects] (logic/step mid {:event :undo})]
      (is (= [26] (:hops mid)))
      (is (= [] effects))
      (is (= [] (:hops undone)))
      (is (nil? (:selected undone)))
      (is (= (:pos s) (:pos undone)))
      (is (= :d (:piece (square undone 40))))
      (is (= :l (:piece (square undone 33))))))
  (testing "while the computer's move slides"
    (let [[s _] (settle (-> (fresh) (click 40) (click 33)))
          [sliding _] (logic/step s {:event :search-done
                                     :move (first (r/legal-moves rules (:pos s)))
                                     :search-id (:search-id s) :game-id (:game-id s)})
          [undone _] (logic/step sliding {:event :undo})]
      (is (nil? (:anim undone)))
      (is (= (r/start rules) (:pos undone))))))

(deftest new-game
  (let [[s _] (settle (-> (fresh) (click 40) (click 33)))
        [new effects] (logic/step s {:event :new-game})]
    (is (= (r/start rules) (:pos new)))
    (is (= [] (:history new)))
    (is (not (:thinking? new)))
    (is (= [[:cancel-search]] effects))
    (is (not= (:game-id s) (:game-id new)))))

(deftest set-side-starts-a-new-game
  (let [[s _] (settle (-> (fresh) (click 40) (click 33)))
        [light effects] (logic/step s {:event :set-side :side :light})]
    (is (= {:dark :computer :light :human} (:players light)))
    (is (= (r/start rules) (:pos light)))
    (is (= :light (logic/bottom-side light)))
    (is (:thinking? light) "the computer has Dark and moves first")
    (is (= 1 (count (searches effects))))
    (is (some #{[:save-prefs (logic/prefs light)]} effects))
    (is (some #{[:cancel-search]} effects))
    (testing "choosing the side already played changes nothing"
      (is (= [light []] (logic/step light {:event :set-side :side :light}))))
    (testing "undo before the human has moved is a no-op"
      (let [s (reply light (first (r/legal-moves rules (:pos light))))]
        (is (= [s []] (logic/step s {:event :undo})))))))

(deftest init-with-the-computer-first
  (let [[s effects] (logic/init {:players {:dark :computer :light :human} :level 1 :show-moves? false})]
    (is (:thinking? s))
    (is (= 1 (count (searches effects))))
    (is (= 1 (:max-depth (second (first (searches effects))))))))

(deftest settings-save-prefs
  (let [s (fresh)]
    (let [[s5 effects] (logic/step s {:event :set-level :level 5})]
      (is (= 5 (:level s5)))
      (is (= [[:save-prefs (assoc logic/default-prefs :level 5)]] effects)))
    (is (= [s []] (logic/step s {:event :set-level :level 9})))
    (is (= [s []] (logic/step s {:event :set-level :level 3})))
    (let [[off effects] (logic/step s {:event :toggle-show-moves})]
      (is (false? (:show-moves? off)))
      (is (= [[:save-prefs (assoc logic/default-prefs :show-moves? false)]] effects)))))

(deftest clean-prefs
  (is (= logic/default-prefs (logic/clean-prefs nil)))
  (is (= logic/default-prefs (logic/clean-prefs "junk")))
  (is (= logic/default-prefs (logic/clean-prefs [1 2 3])))
  (is (= logic/default-prefs (logic/clean-prefs {:level 9 :players {:dark :human} :show-moves? "yes"})))
  (is (= logic/default-prefs (logic/clean-prefs {:players {:dark :human :light :human}})))
  (is (= {:players {:dark :computer :light :human} :level 1 :show-moves? false}
         (logic/clean-prefs {:players {:dark :computer :light :human} :level 1
                             :show-moves? false :unknown 1}))))

(deftest levels
  (is (= [1 2 3 4 5] (sort (keys logic/levels))))
  (is (every? #(<= (:budget-ms %) 2000) (vals logic/levels)))
  (is (apply <= (map #(:max-depth (logic/levels %)) [1 2 3 4 5]))))

(deftest game-over-status
  (testing "the human wins, and no search is asked for"
    (let [s (with-position (fresh)
              [". . . . . . . l" empty-row ". . . . . D . D" empty-row
               empty-row empty-row empty-row empty-row] :dark)
          [s effects] (settle (-> s (click 23) (click 14)))]
      (is (= [] (searches effects)))
      (is (not (:thinking? s)))
      (is (= "You win: Light cannot move" (:text (logic/status s))))))
  (testing "the human wins by taking the last piece"
    (let [s (with-position (fresh)
              [empty-row empty-row empty-row empty-row
               ". . . l . . . ." ". . d . . . . ." empty-row empty-row] :dark)
          [s _] (settle (-> s (click 42) (click 28)))]
      (is (= {:text "You win: Light has no pieces left" :dark 1 :light 0} (logic/status s)))))
  (testing "the computer wins"
    (let [s (with-position (fresh)
              [". . . . . . . l" empty-row ". . . . . D . D" empty-row
               empty-row empty-row empty-row empty-row] :dark)
          s (assoc s :players {:dark :computer :light :human})
          [s _] (logic/step (assoc s :thinking? true)
                            {:event :search-done :move {:from 23 :path [14] :captures []}
                             :search-id (:search-id s) :game-id (:game-id s)})
          [s _] (settle s)]
      (is (= "Cleckers wins: you cannot move" (:text (logic/status s))))))
  (testing "the computer takes the human's last piece"
    (let [s (-> (with-position (fresh)
                  [empty-row empty-row empty-row
                   ". . . . l . . ." ". . . d . . . ." empty-row empty-row empty-row] :light)
                (assoc :thinking? true))
          [s _] (logic/step s {:event :search-done :move {:from 28 :path [42] :captures [35]}
                               :search-id (:search-id s) :game-id (:game-id s)})
          [s _] (settle s)]
      (is (= {:text "Cleckers wins: you have no pieces left" :dark 0 :light 1}
             (logic/status s)))))
  (testing "with no human, or two, the sides are named"
    (let [s (-> (with-position (fresh)
                  [". . . . . . . l" empty-row ". . . . . D . ." ". . . . . . D ."
                   empty-row empty-row empty-row empty-row] :light)
                (assoc :players {:dark :computer :light :computer}))]
      (is (nil? (r/result rules (:pos s))))
      (is (= "Dark wins: Light has no pieces left"
             (:text (logic/status (assoc-in s [:pos :board 7] nil)))))))
  (testing "draws"
    (let [kings [". . . . . . . L" empty-row empty-row empty-row
                 empty-row empty-row empty-row "D . . . . . . ."]
          s (with-position (fresh) kings :dark)]
      (is (= "Draw: 40 moves without a capture"
             (:text (logic/status (assoc-in s [:pos :quiet] 80)))))
      (is (= "Draw by repetition"
             (:text (logic/status (assoc-in s [:pos :seen] {[(get-in s [:pos :board]) :dark] 3})))))))
  (testing "no markers once the game is over"
    (let [s (with-position (fresh)
              [". . . . . . . L" empty-row empty-row empty-row
               empty-row empty-row empty-row "D . . . . . . ."] :dark)
          s (assoc-in s [:pos :quiet] 80)]
      (is (= #{} (flagged s :must-capture?)))
      (is (= #{} (flagged s :target?))))))

(deftest show-moves-off
  (let [s (first (logic/step (fresh) {:event :toggle-show-moves}))
        selected (click s 40)]
    (is (= #{40} (flagged selected :selected?)))
    (is (= #{} (flagged selected :target?)))
    (is (some? (:anim (click selected 33))) "moves work the same")
    (let [capture (with-position s
                    [empty-row empty-row empty-row empty-row
                     ". . . l . . . ."
                     ". . d . . . d ."
                     empty-row empty-row] :dark)]
      (is (= #{} (flagged capture :must-capture?)))
      (is (= "You must capture" (:text (logic/status capture)))))))

;; ------------------------------------------------------------ drag and drop

(defn- press [s cell]
  (first (logic/step s {:event :square-pressed :cell cell})))

(defn- release [s cell]
  (first (logic/step s {:event :pointer-released :cell cell})))

(deftest pressing-a-piece-picks-it-up
  (let [s (press (fresh) 40)]
    (is (= 40 (:selected s)))
    (is (:dragging? s))
    (is (= {:piece :d :cell 40} (logic/carried s)))
    (is (= #{40} (flagged s :selected?)))
    (is (= #{40} (flagged s :moving?)) "the grid leaves its square empty while it is carried")
    (is (= #{33} (flagged s :target?)))
    (is (nil? (logic/motion s))))
  (testing "a piece that cannot move, an enemy piece and an empty square are not picked up"
    (doseq [cell [56 17 33]]
      (let [s (press (fresh) cell)]
        (is (nil? (:selected s)))
        (is (not (:dragging? s)))
        (is (nil? (logic/carried s)))))))

(deftest press-and-release-on-one-square-is-a-click
  (testing "on a piece: picked up, and it stays in hand"
    (let [s (-> (fresh) (press 40) (release 40))]
      (is (= 40 (:selected s)))
      (is (not (:dragging? s)))
      (is (nil? (logic/carried s)))
      (is (= #{} (flagged s :moving?)))))
  (testing "on the piece already in hand: put down"
    (let [s (-> (fresh) (press 40) (release 40) (press 40) (release 40))]
      (is (nil? (:selected s)))))
  (testing "on another piece: that one instead"
    (is (= 42 (:selected (-> (fresh) (press 40) (release 40) (press 42) (release 42))))))
  (testing "on a landing square: the piece slides there, as a click always did"
    (let [s (-> (fresh) (press 40) (release 40) (press 33) (release 33))]
      (is (= {:from 40 :path [33] :captures []} (:move (:anim s))))
      (is (= [33] (:hops s)))))
  (testing "on a square it cannot go to: put down"
    (is (nil? (:selected (-> (fresh) (press 40) (release 40) (press 20) (release 20))))))
  (testing "pressed on one empty square and released on another: nothing"
    (let [s (-> (fresh) (press 40) (release 40))]
      (is (= s (-> s (press 33) (release 35)))))))

(deftest dropping-a-piece-on-a-landing-square-moves-it-at-once
  (let [carrying (press (fresh) 40)
        [s effects] (logic/step carrying {:event :pointer-released :cell 33})]
    (is (nil? (:anim s)) "no slide: the piece is already there")
    (is (not (:dragging? s)))
    (is (= :d (get-in s [:pos :board 33])))
    (is (nil? (get-in s [:pos :board 40])))
    (is (:thinking? s))
    (is (= 1 (count (searches effects))))
    (is (= 1 (count (:history s))))
    (testing "undo takes it back"
      (is (= (r/start rules) (:pos (first (logic/step s {:event :undo}))))))))

(deftest dropping-a-piece-anywhere-else-puts-it-back-in-hand
  (doseq [cell [20 35 41 nil]]
    (let [[s effects] (logic/step (press (fresh) 40) {:event :pointer-released :cell cell})]
      (is (= [] effects))
      (is (= (r/start rules) (:pos s)))
      (is (= 40 (:selected s)) (str "dropped on " cell))
      (is (not (:dragging? s)))
      (is (nil? (logic/carried s))))))

(deftest a-multiple-jump-by-dragging
  (let [s (with-position (fresh) two-captures :dark)
        start-pos (:pos s)
        [s effects] (logic/step (press s 40) {:event :pointer-released :cell 26})]
    (is (= [] effects))
    (is (nil? (:anim s)))
    (is (= [26] (:hops s)))
    (is (= start-pos (:pos s)) "not played until the last hop")
    (is (= "Keep jumping" (:text (logic/status s))))
    (is (= :d (:piece (square s 26))))
    (is (nil? (:piece (square s 33))))
    (is (= #{12} (flagged s :target?)))
    (testing "only the piece in hand can be picked up again"
      (is (not (:dragging? (press s 46))))
      (is (= s (-> s (press 46) (release 46))))
      (is (= s (-> s (press 26) (release 26))) "and it cannot be put down"))
    (testing "the next hop dragged"
      (let [carrying (press s 26)]
        (is (= {:piece :d :cell 26} (logic/carried carrying)))
        (is (= #{26} (flagged carrying :moving?)))
        (let [[done effects] (logic/step carrying {:event :pointer-released :cell 12})]
          (is (= :d (get-in done [:pos :board 12])))
          (is (= 2 (count (filter #{:l} (get-in done [:pos :board])))))
          (is (= [] (:hops done)))
          (is (= 1 (count (searches effects)))))))
    (testing "the next hop clicked instead: it slides"
      (let [sliding (-> s (press 12) (release 12))]
        (is (= 1 (:hop (:anim sliding))))
        (is (= :d (get-in (first (settle sliding)) [:pos :board 12])))))
    (testing "undo while carrying goes back to the start of the move"
      (let [[undone _] (logic/step (press s 26) {:event :undo})]
        (is (= [] (:hops undone)))
        (is (not (:dragging? undone)))
        (is (nil? (:selected undone)))))))

(deftest a-dropped-move-that-crowns
  (let [s (with-position (fresh)
            [empty-row ". . d . . . . ." empty-row empty-row
             empty-row empty-row ". l . . . . . ." empty-row] :dark)
        s (-> s (press 10) (release 1))]
    (is (= :D (get-in s [:pos :board 1])))))

(deftest presses-at-the-wrong-time
  (testing "while the computer thinks"
    (let [[s _] (settle (-> (fresh) (click 40) (click 33)))]
      (is (= [s []] (logic/step s {:event :square-pressed :cell 42})))
      (is (= [s []] (logic/step s {:event :pointer-released :cell 42})))))
  (testing "while a piece slides"
    (let [s (-> (fresh) (click 40) (click 33))]
      (is (= [s []] (logic/step s {:event :square-pressed :cell 42})))
      (is (= [s []] (logic/step s {:event :pointer-released :cell 35})))))
  (testing "a release with nothing pressed"
    (let [s (fresh)]
      (is (= [s []] (logic/step s {:event :pointer-released :cell 40})))
      (is (= [s []] (logic/step s {:event :pointer-released :cell nil})))))
  (testing "a press while still carrying, the release having been lost outside the window"
    (let [s (-> (fresh) (press 40) (press 42))]
      (is (= 42 (:selected s)))
      (is (= {:piece :d :cell 42} (logic/carried s))))
    (let [s (-> (fresh) (press 40) (press 20) (release 20))]
      (is (not (:dragging? s)))
      (is (nil? (:selected s)))))
  (testing "a new game while carrying"
    (let [[s _] (logic/step (press (fresh) 40) {:event :new-game})]
      (is (not (:dragging? s)))
      (is (nil? (logic/carried s))))))

(deftest picking-up-by-pressing-clears-the-computers-marks
  (let [[s _] (settle (-> (fresh) (click 40) (click 33)))
        done (reply s (first (r/legal-moves rules (:pos s))))]
    (is (= 2 (count (flagged done :last-move?))))
    (is (= #{} (flagged (press done 42) :last-move?)))))
