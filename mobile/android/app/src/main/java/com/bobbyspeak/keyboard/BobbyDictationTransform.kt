package com.bobbyspeak.keyboard

internal data class BobbyDictationOutcome(
    val text: String,
    val errorMessage: String?
)

internal data class BobbyDictationSelection(
    val action: BobbyTextAction,
    val tone: ImeTone
)

internal object BobbyDictationTransform {
    fun execute(
        raw: String,
        selection: BobbyDictationSelection,
        actionRunner: (
            text: String,
            action: BobbyTextAction,
            tone: ImeTone
        ) -> CloudflareResult<String>
    ): BobbyDictationOutcome =
        outcome(
            raw = raw,
            result = actionRunner(raw, selection.action, selection.tone)
        )

    fun outcome(raw: String, result: CloudflareResult<String>): BobbyDictationOutcome =
        when (result) {
            is CloudflareResult.Success -> BobbyDictationOutcome(
                text = result.value.takeIf { it.isNotBlank() } ?: raw,
                errorMessage = null
            )
            is CloudflareResult.Failure -> BobbyDictationOutcome(
                text = raw,
                errorMessage = result.message
            )
        }

    fun finalText(raw: String, result: CloudflareResult<String>): String =
        outcome(raw, result).text
}

/**
 * Resolves what to run over a finished take.
 *
 * With no Type selected this is [BobbyActionCatalog.dictation] — the same
 * grammar pass the desktop extension applies to plain dictation — not
 * [BobbyActionCatalog.clean], which is a Type the user opts into.
 */
internal fun selectActionForDictation(
    selectedId: String?,
    actions: List<BobbyTextAction>
): BobbyTextAction {
    if (selectedId == null || selectedId == BobbyActionCatalog.DICTATION_ID) {
        return BobbyActionCatalog.dictation
    }
    return actions.firstOrNull { it.id == selectedId } ?: BobbyActionCatalog.dictation
}

internal fun resolveDictationSelection(
    selectedId: String?,
    actions: List<BobbyTextAction>,
    tone: ImeTone
): BobbyDictationSelection =
    BobbyDictationSelection(
        action = selectActionForDictation(selectedId, actions),
        tone = tone
    )
