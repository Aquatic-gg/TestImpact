package gg.aquatic.testimpact.recall

/**
 * One task the wide-change rule turned into a full run although a selection had been computed. [selectedShare] is the selected
 * classes over the candidates; [covered] tells whether every class that failed in the task was inside that selection, so
 * running only the selection would have caught the mutant there.
 */
internal data class WideChangeCase(val selectedShare: Double, val covered: Boolean)
