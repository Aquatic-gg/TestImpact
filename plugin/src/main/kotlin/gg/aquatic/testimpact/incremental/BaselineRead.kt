package gg.aquatic.testimpact.incremental

/** What the store holds for one task and commit. */
internal sealed interface BaselineRead {
    data object Missing : BaselineRead

    /** A file is there but is not a valid record. */
    data object Corrupt : BaselineRead

    data class Found(val record: BaselineRecord) : BaselineRead
}
