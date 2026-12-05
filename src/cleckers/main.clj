(ns cleckers.main
  (:require [io.github.humbleui.ui :as ui]))

(ui/defcomp app []
  [ui/center
   [ui/label {:paint {:fill 0xFFB3825C}} "Cleckers"]])

;; The window watches this atom, not the var: a reload (clj-reload keeps
;; defonce'd values) resets it and the open window redraws.
(defonce *app (atom nil))
(reset! *app app)

(defn start!
  "Opens the window. `opts` are merged into the window's options."
  [opts]
  (ui/start-app!
    (ui/window (merge {:title "Cleckers" :width 720 :height 860 :bg-color 0xFF000000} opts)
               *app)))

(defn -main [& _]
  (start! {}))
