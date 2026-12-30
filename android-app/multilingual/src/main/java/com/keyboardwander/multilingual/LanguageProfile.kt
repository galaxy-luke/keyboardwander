package com.keyboardwander.multilingual

enum class NumberRowPolicy {
    FOLLOW_EN,
    FORCE_OFF,
    FORCE_ON,
}

enum class SpacePolicy {
    COMMIT_AND_SPACE,
    COMMIT_TOP_NO_SPACE_ELSE_SPACE,
}

data class ExtLayoutRequest(
    val shiftState: ExtShiftState,
    val withNumberRow: Boolean = false,
    val showGlobeKey: Boolean = false,
    val enterLabel: String = "↵",
    val enterSubLabel: String = "",
)

data class LanguageProfile(
    val id: String,
    val ordinalIndex: Int,
    val displayName: String,
    val shortLabel: String,
    val keyBadge: String,
    val spaceLabel: String,
    val numberRowPolicy: NumberRowPolicy,
    val spacePolicy: SpacePolicy,
    val isRtl: Boolean = false,
    val dictKind: Int? = null,
    val layoutFactory: (ExtLayoutRequest) -> List<List<ExtKeyCell>>,
    val composerFactory: (() -> ExtComposer)?,
)
