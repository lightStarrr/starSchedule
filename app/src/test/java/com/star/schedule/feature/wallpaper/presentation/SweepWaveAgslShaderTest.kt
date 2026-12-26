package com.star.schedule.feature.wallpaper.presentation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SweepWaveAgslShaderTest {

    @Test
    fun `sweep wave agsl avoids direct fract calls and uses positive-domain helper`() {
        val codeWithoutComments = SWEEP_WAVE_AGSL
            .lineSequence()
            .filterNot { it.trimStart().startsWith("//") }
            .joinToString("\n")
        val rawFractCall = Regex("""(?<![A-Za-z0-9_])fract\s*\(""")
        assertFalse(
            "SWEEP_WAVE_AGSL must not call native fract() directly",
            rawFractCall.containsMatchIn(codeWithoutComments),
        )
        assertTrue(SWEEP_WAVE_AGSL.contains("float posFract("))
    }

    @Test
    fun `sweep wave agsl declares all required shaders and scalar uniforms without uniform arrays`() {
        val expectedShaders = listOf("uC0", "uC1", "uC2", "uR0", "uR1", "uR2")
        for (shaderName in expectedShaders) {
            assertTrue(
                "Missing input shader $shaderName",
                Regex("""uniform\s+shader\s+$shaderName\s*;""").containsMatchIn(SWEEP_WAVE_AGSL),
            )
        }

        val expectedUniforms = listOf(
            "uSize",
            "uPx",
            "uFlip",
            "uFrontOrigin",
            "uFrontGeom",
            "uFrontMotion",
            "uFrontRim",
            "uFrontFlags",
            "uContent",
            "uRevealed",
            "uLens",
            "uSame",
            "uFloor",
            "uAmplitude",
            "uLensWidth",
            "uAberration",
            "uBlur",
            "uBlurAhead",
            "uBlurBehind",
            "uNear",
            "uPal0",
            "uPal1",
            "uPal2",
            "uPal3",
            "uPal4",
            "uPal5",
            "uPal6",
            "uPalCount",
            "uAhead",
            "uBehind",
            "uLead",
            "uTail",
            "uStrength",
            "uRimWidth",
            "uRimSoftness",
            "uCorner",
            "uUneven",
            "uPulse",
            "uHairW",
            "uHairO",
            "uHairWhite",
            "uLight",
            "uLump0",
            "uLump1",
            "uLump2",
            "uLump3",
            "uLump4",
            "uLump5",
            "uLump6",
        )
        for (uniform in expectedUniforms) {
            assertTrue(
                "Missing uniform $uniform in SWEEP_WAVE_AGSL",
                Regex("""uniform\s+\w+\s+$uniform\s*;""").containsMatchIn(SWEEP_WAVE_AGSL),
            )
            val occurrences = Regex("""\b$uniform\b""").findAll(SWEEP_WAVE_AGSL).count()
            assertTrue(
                "Uniform $uniform is declared but never referenced in shader body",
                occurrences >= 2,
            )
        }

        assertFalse(
            "Avoid uniform arrays in AGSL for broad Android 13+ GPU driver compatibility",
            Regex("""uniform\s+\w+\s+\w+\s*\[""").containsMatchIn(SWEEP_WAVE_AGSL),
        )
    }
}
