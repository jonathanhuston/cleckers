(ns cleckers.main
  "The only impure namespace: the state, dispatch, the effects (search,
  timers, the prefs file), the clock that slides a piece, and the window."
  (:gen-class)
  (:require [cleckers.logic :as logic]
            [cleckers.rules :as r]
            [cleckers.search :as search]
            [cleckers.view :as view]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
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

(defonce ^:private lock (Object.))
(defonce ^:private search-cancel (atom (atom false)))
(defonce ^:private ticker (atom nil))

(def ^:private tick-ms "The clock's period while a piece slides." 8)

(declare dispatch!)

;; ------------------------------------------------------------------ effects

(defn- run-search!
  "Searches on a thread of its own and dispatches the answer, never sooner
  than :min-ms. A cancelled search says nothing."
  [{:keys [rules-id pos max-depth budget-ms min-ms search-id game-id]}]
  (let [cancelled? (atom false)
        started (System/currentTimeMillis)
        deadline (+ started budget-ms)]
    (reset! search-cancel cancelled?)
    (future
      (try
        (let [found (search/best-move
                     (r/by-id rules-id) pos
                     {:evaluate (search/evaluator rules-id)
                      :max-depth max-depth
                      :order shuffle
                      :stop? #(or @cancelled? (> (System/currentTimeMillis) deadline))})
              wait (- (+ started min-ms) (System/currentTimeMillis))]
          (when (pos? wait) (Thread/sleep (long wait)))
          (when-not @cancelled?
            (dispatch! {:event :search-done :move (:move found)
                        :search-id search-id :game-id game-id})))
        (catch Throwable t
          (binding [*out* *err*]
            (println "Cleckers: the search failed:" t)))))))

(defn- run-effect! [[kind a b]]
  (case kind
    :search (run-search! a)
    :cancel-search (reset! @search-cancel true)
    :after (util/schedule #(dispatch! b) a)
    :save-prefs (save-prefs! (prefs-file) a)))

(defn- stop-ticker! []
  (when-let [cancel @ticker]
    (cancel)
    (reset! ticker nil)))

(defn- start-ticker!
  "Advances *progress from 0 to 1 over the hop's time, then stops."
  [{:keys [id ms]}]
  (stop-ticker!)
  (let [started (System/nanoTime)]
    (reset! *progress {:id id :t 0})
    (reset! ticker
            (util/schedule
             (fn []
               (let [t (min 1.0 (/ (- (System/nanoTime) started) (* ms 1e6)))]
                 (when (= id (:id @*progress))
                   (reset! *progress {:id id :t t}))
                 (when (>= t 1.0) (stop-ticker!))))
             tick-ms tick-ms))))

(defn dispatch!
  "Applies an event to the state and runs the effects. Events come from the
  window's thread, the search's and the timer's, so one at a time."
  [event]
  (locking lock
    (let [before @*state
          [state effects] (logic/step before event)]
      (when-not (identical? state before)
        (when (and (:anim state) (not= (:id (:anim state)) (:id (:anim before))))
          (start-ticker! (:anim state)))
        (reset! *state state))
      (run! run-effect! effects)))
  nil)

;; ------------------------------------------------------------------- window

(ui/defcomp app []
  [view/screen @*state dispatch! *progress])

;; The window watches this atom, not the var: a reload (clj-reload keeps
;; defonce'd values) resets it and the open window redraws.
(defonce *app (atom nil))
(reset! *app app)

(defn start!
  "Loads the settings, starts a game and opens the window. `opts` are
  merged into the window's options."
  [opts]
  (let [[state effects] (logic/init (load-prefs (prefs-file)))]
    (locking lock
      (reset! *state state)
      (run! run-effect! effects)))
  (ui/start-app!
   (ui/window (merge {:title "Cleckers" :width 720 :height 860 :bg-color 0xFF000000} opts)
              *app)))

(defn -main [& _]
  (start! {}))
