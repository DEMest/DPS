(ns c5.core
  (:import [java.util.concurrent CyclicBarrier TimeUnit])
  (:gen-class))

(defn- transact [restarts f]
  (let [attempts (volatile! 0)
        result (dosync
                 (vswap! attempts inc)
                 (f))]
    (when (> @attempts 1)
      (swap! restarts + (dec @attempts)))
    result))

(defn- try-take! [forks done restarts]
  (transact restarts
    (fn []
      (or (some #(:busy @%) forks)
          (doseq [fork forks]
            (alter fork assoc :busy done))))))

(defn- take-together! [forks done restarts]
  (loop []
    (if-let [busy (try-take! forks done restarts)]
      (do @busy (recur))
      true)))

(defn- take-separately! [[left right] done restarts ^CyclicBarrier barrier]
  (try-take! [left] done restarts)
  (.await barrier 5 TimeUnit/SECONDS)
  (let [busy (try-take! [right] done restarts)]
    (.await barrier 5 TimeUnit/SECONDS)
    (nil? busy)))

(defn- release! [forks done restarts ate?]
  (transact restarts
    (fn []
      (doseq [fork forks]
        (alter fork assoc :busy nil)
        (when ate?
          (alter fork update :uses inc)))))
  (deliver done true))

(defn- dine [forks eat-ms restarts barrier]
  (let [done (promise)
        both? (if barrier
                (take-separately! forks done restarts barrier)
                (take-together! forks done restarts))]
    (if both?
      (try
        (Thread/sleep eat-ms)
        (finally
          (release! forks done restarts true)))
      (release! [(first forks)] done restarts false))))

(defn simulate [n think-ms eat-ms rounds & [livelock?]]
  (when-not (and (pos-int? n) (>= n 2)
                 (every? nat-int? [think-ms eat-ms rounds]))
    (throw (IllegalArgumentException. "n >= 2, think-ms >= 0, eat-ms >= 0, rounds >= 0")))
  (let [forks (vec (repeatedly n #(ref {:busy nil :uses 0})))
        restarts (atom 0)
        barrier (when livelock? (CyclicBarrier. n))
        start (System/nanoTime)
        philosophers
        (mapv (fn [i]
                (let [pair [(forks i) (forks (mod (inc i) n))]]
                  (future
                    (dotimes [_ rounds]
                      (Thread/sleep think-ms)
                      (dine pair eat-ms restarts barrier)))))
              (range n))]
    (run! deref philosophers)
    {:time-ms (/ (- (System/nanoTime) start) 1e6)
     :restarts @restarts
     :uses (mapv #(:uses @%) forks)}))

(defn -main [& args]
  (try
    (let [[n think eat rounds mode & extra] (if (seq args) args ["5" "10" "10" "100"])]
      (when (or extra (nil? rounds) (and mode (not= mode "livelock")))
        (throw (IllegalArgumentException. "lein run n think-ms eat-ms rounds [livelock]")))
      (prn (simulate (parse-long n) (parse-long think) (parse-long eat) (parse-long rounds)
                     (= mode "livelock"))))
    (finally
      (shutdown-agents))))
