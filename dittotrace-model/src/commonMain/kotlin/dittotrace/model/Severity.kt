package dittotrace.model

/** How much a fault matters. An excluded one is known and let pass. */
enum class Severity { IGNORED, EXCLUDED, WARNING, ERROR }
