package com.example.prompt

import com.example.model.PromptDraft

data class ExamplePromptPreset(
    val id: String,
    val label: String,
    val fullSummary: String,
    val draft: PromptDraft
)

/**
 * Builds structured cinematic prompts following the studio formula:
 * [Main scene description] + [Motion/action description] + [Environment/lighting/mood]
 * + [Camera style and cinematography] + [Audio description]
 */
object PromptEngineer {

    val presets: List<ExamplePromptPreset> = listOf(
        ExamplePromptPreset(
            id = "cinematic_kitchen",
            label = "Cinematic Kitchen",
            fullSummary = "A wide shot of a professional kitchen, a chef grilling shrimp over a high flame. The flames rise with a sizzling sound, and the oil crackles. Medium close-up, warm lighting, shot like a 35mm film.",
            draft = PromptDraft(
                mainScene = "A wide shot of a professional kitchen where a chef grills shrimp in a cast-iron pan over a high flame",
                motionAction = "Flames rise swiftly as the chef tosses the shrimp in hot oil",
                environmentMood = "Warm amber tungsten lighting, energetic culinary atmosphere",
                cameraStyle = "Medium close-up transition, shot like 35mm film with rich contrast",
                audioDescription = "Bright sizzling sound, crackling oil, subtle kitchen clatter"
            )
        ),
        ExamplePromptPreset(
            id = "natural_cat",
            label = "Sunlit Cat",
            fullSummary = "A small cat resting in sunlight, its tail moving slowly. A soft purring sound in the background, extreme close-up, shallow depth of field, calm and cozy.",
            draft = PromptDraft(
                mainScene = "A small cat resting peacefully on a woven blanket in warm afternoon sunlight",
                motionAction = "Its tail sways slowly while its chest rises and falls gently",
                environmentMood = "Calm, cozy, golden sunbeams and soft dust motes",
                cameraStyle = "Extreme close-up, shallow depth of field, natural film look",
                audioDescription = "Soft rhythmic purring sound in the background, quiet room ambience"
            )
        )
    )

    private val restrictedKeywordPatterns = listOf(
        Regex("\\b(gore|bloodshed|behead|dismember|murder|assault|torture)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(gunshot|firearm|rifle|handgun|explosive|bomb|weaponize)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(nsfw|nude|explicit|pornographic)\\b", RegexOption.IGNORE_CASE)
    )

    /**
     * Assembles the final prompt string sent to Gemini Omni Flash or Veo.
     */
    fun buildFinalPrompt(draft: PromptDraft): String {
        val parts = listOf(
            draft.mainScene.trim(),
            draft.motionAction.trim(),
            draft.environmentMood.trim(),
            draft.cameraStyle.trim(),
            draft.audioDescription.trim().let { audio ->
                if (audio.isNotEmpty() && !audio.contains("sound", ignoreCase = true) && !audio.contains("audio", ignoreCase = true)) {
                    "Synchronized audio: $audio"
                } else {
                    audio
                }
            }
        ).filter { it.isNotBlank() }

        return parts.joinToString(separator = ". ") { segment ->
            segment.trimEnd('.', ' ')
        }.let { combined ->
            if (combined.isBlank()) "" else "$combined."
        }
    }

    /**
     * Lightweight pre-flight policy advisory so users can adjust potentially sensitive wording
     * before submitting a request.
     */
    fun checkSafetyAdvisory(prompt: String): String? {
        if (prompt.isBlank()) return null
        val hasRestricted = restrictedKeywordPatterns.any { it.containsMatchIn(prompt) }
        return if (hasRestricted) {
            "Your prompt may trigger Google's content safety filters (violence, weapons, or explicit themes). Consider using neutral, descriptive language."
        } else {
            null
        }
    }
}
