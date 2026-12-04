package com.star.schedule.feature.importing.ai.presentation.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrismRadialAuroraShaderTest {

    @Test
    fun `prism radial agsl avoids direct fract calls and uses positive-domain helpers`() {
        val codeWithoutComments = PRISM_RADIAL_AGSL
            .lineSequence()
            .filterNot { it.trimStart().startsWith("//") }
            .joinToString("\n")
        val rawFractCall = Regex("""(?<![A-Za-z0-9_])fract\s*\(""")
        assertFalse(
            "AGSL shader must not call native fract() directly because negative-domain behavior differs across GPUs",
            rawFractCall.containsMatchIn(codeWithoutComments),
        )
        assertTrue(PRISM_RADIAL_AGSL.contains("float posFract("))
        assertTrue(PRISM_RADIAL_AGSL.contains("float2 posFract2("))
        assertTrue(PRISM_RADIAL_AGSL.contains("float2 wrapPos256("))
    }

    @Test
    fun `prism radial agsl declares all expected uniforms`() {
        val expectedUniforms = listOf(
            "uRes",
            "uCenter",
            "uDpr",
            "uTime",
            "uDark",
            "uReach",
            "uIntensity",
            "uPresence",
            "uEffectivePresence",
            "uPrism",
            "uSurge",
            "uStretch",
        )
        for (uniform in expectedUniforms) {
            assertTrue(
                "Missing uniform $uniform in PRISM_RADIAL_AGSL",
                Regex("""uniform\s+\w+\s+$uniform\s*;""").containsMatchIn(PRISM_RADIAL_AGSL),
            )
        }
    }

    @Test
    fun `prism condense agsl avoids direct fract calls and declares condensation uniforms`() {
        val codeWithoutComments = PRISM_CONDENSE_AGSL
            .lineSequence()
            .filterNot { it.trimStart().startsWith("//") }
            .joinToString("\n")
        val rawFractCall = Regex("""(?<![A-Za-z0-9_])fract\s*\(""")
        assertFalse(
            "PRISM_CONDENSE_AGSL must not call native fract() directly",
            rawFractCall.containsMatchIn(codeWithoutComments),
        )
        val expectedUniforms = listOf(
            "uRes",
            "uCenter",
            "uAvatarTop",
            "uTableOrigin",
            "uTableSize",
            "uSoftScale",
            "uDpr",
            "uTime",
            "uDark",
            "uReach",
            "uIntensity",
            "uPresence",
            "uEffectivePresence",
            "uPrism",
            "uCondense",
            "uSettleGlobal",
            "uPrimaryBlockRgb",
            "uPrimaryOutlineRgb",
            "uPrimaryTextRgb",
            "uTertiaryBlockRgb",
            "uTertiaryOutlineRgb",
            "uTertiaryBadgeRgb",
            "uTertiaryTextRgb",
            "uOnTertiaryBadgeRgb",
            "uAxisTextTargetRgb",
            "uSharpBlockShader",
            "uSharpTextShader",
            "uSoftShader",
        )
        for (uniform in expectedUniforms) {
            assertTrue(
                "Missing uniform $uniform in PRISM_CONDENSE_AGSL",
                Regex("""uniform\s+\w+\s+$uniform\s*;""").containsMatchIn(PRISM_CONDENSE_AGSL),
            )
        }
    }
}
