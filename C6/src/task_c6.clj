(ns task-c6
  (:gen-class))

(def empty-map {:forward {} :backward {}})

(defn route [route-map from to price tickets-num]
  (let [desc {:price price :tickets (ref tickets-num :validator #(>= % 0))}]
    (-> route-map
        (assoc-in [:forward from to] desc)
        (assoc-in [:backward to from] desc))))

(defn- cheapest-path [backward from to]
  (loop [pending {to {:price 0 :path '()}}
         visited #{}]
    (when (seq pending)
      (let [[city best] (apply min-key (comp :price val) pending)]
        (if (= city from)
          best
          (let [visited (conj visited city)
                paths (for [[prev {:keys [price tickets]}] (backward city)
                            :when (and (not (visited prev)) (pos? @tickets))
                            :let [cost (+ price (:price best))]
                            :when (< cost (get-in pending [prev :price] ##Inf))]
                        [prev {:price cost :path (conj (:path best) city)}])]
            (recur (into (dissoc pending city) paths) visited)))))))

(defn book-tickets [route-map from to]
  (if (= from to)
    {:path '() :price 0}
    (dosync
      (when-let [starts (:starts route-map)]
        (swap! starts inc))
      (if-let [booking (cheapest-path (:backward route-map) from to)]
        (do
          (doseq [[a b] (partition 2 1 (cons from (:path booking)))]
            (alter (get-in route-map [:forward a b :tickets]) dec))
          booking)
        {:error :no-tickets}))))

(defn- new-routes []
  (-> empty-map
      (route "City1" "Capital"    200 5)
      (route "Capital" "City1"    250 5)
      (route "City2" "Capital"    200 5)
      (route "Capital" "City2"    250 5)
      (route "City3" "Capital"    300 3)
      (route "Capital" "City3"    400 3)
      (route "City1" "Town1_X"    50 2)
      (route "Town1_X" "City1"    150 2)
      (route "Town1_X" "TownX_2"  50 2)
      (route "TownX_2" "Town1_X"  150 2)
      (route "TownX_2" "City2"    50 3)
      (route "City2" "TownX_2"    150 3)
      (route "City2" "Town2_3"    50 2)
      (route "Town2_3" "City2"    150 2)
      (route "Town2_3" "City3"    50 3)
      (route "City3" "Town2_3"    150 2)))

(def spec1 (new-routes))

(defn booking-future [route-map from to init-delay loop-delay]
  (future
    (Thread/sleep init-delay)
    (loop [bookings []]
      (Thread/sleep loop-delay)
      (let [booking (book-tickets route-map from to)]
        (if (:error booking)
          bookings
          (recur (conj bookings booking)))))))

(defn print-bookings [name bookings]
  (println (str name ":") (count bookings) "bookings")
  (doseq [{:keys [price path]} bookings]
    (println "price:" price "path:" path)))

(def ^:private customers [["City1" "City3"] ["City1" "City2"] ["City2" "City3"]])

(defn simulate [delays]
  (let [starts (atom 0)
        routes (assoc (new-routes) :starts starts)
        workers (mapv (fn [[from to] [init-delay loop-delay]]
                        (booking-future routes from to init-delay loop-delay))
                      customers delays)
        bookings (mapv deref workers)
        requests (+ (count workers) (reduce + (map count bookings)))]
    {:bookings bookings :starts @starts :restarts (- @starts requests)}))

(defn run []
  (let [{:keys [bookings starts restarts]} (simulate [[0 9] [3 9] [6 9]])]
    (doseq [[[from to] results] (map vector customers bookings)]
      (print-bookings (str from "->" to) results))
    (println "STM starts:" starts "restarts:" restarts)))

(defn -main [& _]
  (try
    (run)
    (finally
      (shutdown-agents))))
