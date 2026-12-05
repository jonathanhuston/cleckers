(ns cleckers.main
  "The only impure namespace: the state, dispatch, the effects (search,
  timers, the prefs file), the clock that slides a piece, and the window.

  One rule holds it together: the state and the slide's progress change on
  the window's thread and nowhere else (see `on-ui`)."
  (:gen-class)
  (:require [cleckers.logic :as logic]
            [cleckers.rules :as r]
            [cleckers.search :as search]
            [cleckers.view :as view]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [io.github.humbleui.app :as app]
            [io.github.humbleui.ui :as ui]
            [io.github.humbleui.util :as util]))

;; -------------------------------------------------------------------- prefs

(defn prefs-file
  "Where the settings are kept: Application Support on the Mac,
  $XDG_CONFIG_HOME or ~/.config elsewhere."
  ^java.io.File []
  (let [home (System/getProperty "user.home")]
    (if (re-find #"(?i)mac" (System/getProperty "os.name" ""))
      (io/file home "Library" "Application Support" "Cleckers" "prefs.edn")
      (io/file (or (System/getenv "XDG_CONFIG_HOME") (io/file home ".config"))
               "cleckers" "prefs.edn"))))

(defn load-prefs
  "The saved settings; the defaults for anything missing, unreadable or
  not valid."
  [file]
  (logic/clean-prefs
   (try
     (edn/read-string (slurp file))
     (catch Throwable _ nil))))

(defn save-prefs!
  "Writes the settings; a failure is reported and otherwise ignored."
  [file prefs]
  (try
    (io/make-parents file)
    (spit file (pr-str prefs))
    (catch Throwable t
      (binding [*out* *err*]
        (println "Cleckers: could not save settings:" (.getMessage t))))))

;; -------------------------------------------------------------------- state

(defonce *state (ui/signal nil))

;; How far the hop now sliding has got: {:id anim-id :t 0..1}. Only the
;; moving piece reads it, so a tick redraws that piece and nothing else.
(defonce *progress (ui/signal {:id nil :t 0}))

;; The mouse, for drag and drop: how far it has moved since it went down on
;; the board, and the cell the pointer is over. The view keeps both.
(defonce *drag (ui/signal {:dx 0 :dy 0}))
(defonce *over (atom nil))

(defonce ^:private search-cancel (atom (atom false)))
(defonce ^:private ticker (atom nil))

(def ^:private tick-ms "The clock's period while a piece slides." 8)

(defn- report [what ^Throwable t]
  (binding [*out* *err*]
    (println (str "Cleckers: " what ":") t)))

(defn- on-ui
  "Runs `f` on the window's thread, soon. Humble UI's signals and its
  rendering are not synchronised: a signal reset from another thread while
  a frame is being rendered can lose its repaint. So every change to the
  state or to the slide's progress, whichever thread it starts on, is made
  on the window's thread."
  [f]
  (app/doui-async
   (try (f) (catch Throwable t (report "an event failed" t)))))

(declare dispatch!)

;; ------------------------------------------------------------------ effects

(defn find-move
  "The computer's move for a search request. A search that throws is
  reported and answered with the first legal move, so the game goes on."
  [{:keys [rules-id pos max-depth]} stop?]
  (let [rules (r/by-id rules-id)]
    (try
      (:move (search/best-move rules pos {:evaluate (search/evaluator rules-id)
                                          :max-depth max-depth
                                          :order shuffle
                                          :stop? stop?}))
      (catch Throwable t
        (report "the search failed" t)
        (first (r/legal-moves rules pos))))))

(defn- run-search!
  "Searches on a thread of its own and dispatches the answer, never sooner
  than :min-ms. A cancelled search says nothing."
  [{:keys [budget-ms min-ms search-id game-id] :as request}]
  (let [cancelled? (atom false)
        started (System/currentTimeMillis)
        deadline (+ started budget-ms)]
    (reset! search-cancel cancelled?)
    (future
      (try
        (let [move (find-move request #(or @cancelled? (> (System/currentTimeMillis) deadline)))
              wait (- (+ started min-ms) (System/currentTimeMillis))]
          (when (pos? wait) (Thread/sleep (long wait)))
          (when-not @cancelled?
            (dispatch! {:event :search-done :move move
                        :search-id search-id :game-id game-id})))
        (catch Throwable t
          (report "the search's answer was lost" t))))))

(defn- run-effect! [[kind a b]]
  (try
    (case kind
      :search (run-search! a)
      :cancel-search (reset! @search-cancel true)
      :after (util/schedule #(dispatch! b) a)
      :save-prefs (save-prefs! (prefs-file) a))
    (catch Throwable t
      (report (str "the effect " kind " failed") t))))

;; The ticker is started, advanced and stopped on the window's thread only.

(defn- stop-ticker! []
  (when-let [cancel @ticker]
    (cancel)
    (reset! ticker nil)))

(defn- tick!
  "Moves the slide with this id on; a tick left over from an earlier slide
  does nothing."
  [id started ms]
  (when (= id (:id @*progress))
    (let [t (min 1.0 (/ (- (System/nanoTime) started) (* ms 1e6)))]
      (reset! *progress {:id id :t t})
      (when (>= t 1.0) (stop-ticker!)))))

(defn- start-ticker!
  "Advances *progress from 0 to 1 over the hop's time, then stops."
  [{:keys [id ms]}]
  (stop-ticker!)
  (let [started (System/nanoTime)]
    (reset! *progress {:id id :t 0})
    (reset! ticker (util/schedule (fn [] (on-ui #(tick! id started ms))) tick-ms tick-ms))))

(defn- apply-step!
  "The new state and its effects, on the window's thread. The effects run
  even if showing the state throws: a search or a timer must not be lost."
  [[state effects]]
  (let [before @*state]
    (try
      (when-not (identical? state before)
        (when (and (:anim state) (not= (:id (:anim state)) (:id (:anim before))))
          (start-ticker! (:anim state)))
        (reset! *state state))
      (finally
        (run! run-effect! effects)))))

(defn dispatch!
  "Applies an event to the state and runs the effects. Events come from the
  window's thread, the search's and the timer's; each is handed to the
  window's thread, so they are applied one at a time, in order."
  [event]
  (on-ui #(apply-step! (logic/step @*state event)))
  nil)

;; ------------------------------------------------------------------- window

(ui/defcomp app []
  [view/screen @*state dispatch! {:*progress *progress :*drag *drag :*over *over}])

;; The window watches this atom, not the var: a reload (clj-reload keeps
;; defonce'd values) resets it and the open window redraws.
(defonce *app (atom nil))
(reset! *app app)

;; The open window, for dev scripts that post events to it.
(defonce *window (atom nil))

(defn start!
  "Loads the settings, starts a game and opens the window. `opts` are
  merged into the window's options."
  [opts]
  (let [[state effects] (logic/init (load-prefs (prefs-file)))]
    (reset! *state state)
    (ui/start-app!
     (reset! *window
             (ui/window (merge {:title "Cleckers" :width 720 :height 860 :bg-color 0xFF000000} opts)
                        *app))
     ;; On the window's thread, once there is a window: the search for the
     ;; computer's first move, when it plays Dark.
     (run! run-effect! effects))))

(defn -main [& _]
  (start! {}))
