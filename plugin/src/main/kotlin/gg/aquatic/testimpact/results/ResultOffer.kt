package gg.aquatic.testimpact.results

/**
 * What the selection of one Test task offers the run that follows it: the keys a green run may record.
 *
 * @property filter the filter fingerprint the keys were computed under; a run under another filter records nothing.
 * @property keys the result key of every keyed class that runs, by class.
 * @property reused how many classes were left out of the run.
 */
internal class ResultOffer(val filter: String, val keys: Map<String, String>, val reused: Int)
