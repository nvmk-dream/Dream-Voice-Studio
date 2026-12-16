package com.example.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
sealed interface StudioRoute {
    @Serializable
    data object Setup : StudioRoute

    @Serializable
    data object Generate : StudioRoute

    @Serializable
    data object Voices : StudioRoute

    @Serializable
    data object RecordSample : StudioRoute

    @Serializable
    data object Settings : StudioRoute

    @Serializable
    data object ModelPacks : StudioRoute

    @Serializable
    data object Credits : StudioRoute
}
