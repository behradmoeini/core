package com.maxrave.domain.data.model.importdata

/** What making a local playlist equal to its original did to it. */
data class PlaylistChange(
    /** Video ids that were not in it before. */
    val added: List<String>,
    val removed: List<String>,
    /** Songs that stayed now stand in another order. */
    val moved: Boolean,
) {
    val nothing: Boolean get() = added.isEmpty() && removed.isEmpty() && !moved
}
