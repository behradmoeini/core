package com.maxrave.kotlinytmusicscraper.models

import kotlinx.serialization.Serializable

/** One row of the unfiltered search page, or its note about the spelling it searched for. */
@Serializable
data class ItemSectionRenderer(
    val contents: List<Content>? = null,
) {
    @Serializable
    data class Content(
        val musicResponsiveListItemRenderer: MusicResponsiveListItemRenderer? = null,
        val showingResultsForRenderer: CorrectedQueryRenderer? = null,
        val didYouMeanRenderer: CorrectedQueryRenderer? = null,
    )

    @Serializable
    data class CorrectedQueryRenderer(
        val correctedQuery: Runs? = null,
        val correctedQueryEndpoint: NavigationEndpoint? = null,
    ) {
        val query: String?
            get() =
                (correctedQueryEndpoint?.searchEndpoint?.query ?: correctedQuery?.runs?.joinToString("") { it.text })
                    ?.takeIf { it.isNotBlank() }
    }
}
