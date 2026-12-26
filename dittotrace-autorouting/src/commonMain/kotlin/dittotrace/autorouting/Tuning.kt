package dittotrace.autorouting

object Tuning { val v = HashMap<String, Double>(); operator fun get(k: String, d: Double) = v[k] ?: d }
