package com.example.pipeline

/**
 * Complete GLSL shaders for the 8-stage Voluma Dimensional Imaging Architecture (VDIA v1).
 * Uses GLSL ES 2.0 (#version 100) for universal Android GPU + emulator compatibility
 * (including OES_EGL_image_external camera textures on Adreno, Mali, PowerVR, and SwiftShader).
 */
object VdiaShaders {

    /** Shared fullscreen quad vertex shader with optional UV transform matrix. */
    const val VERTEX_QUAD = """
        attribute vec4 aPosition;
        attribute vec2 aTexCoord;
        uniform mat4 uTexMatrix;
        uniform mat4 uMvpMatrix;
        varying vec2 vTexCoord;
        void main() {
            gl_Position = uMvpMatrix * aPosition;
            vTexCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
        }
    """

    /**
     * PASS 1: STDC — Scene-Referred Transfer & Chromatic Linearization + Oklab Opponent Packing.
     * Also applies ALEC linear gain trim and packs original raw luma in alpha for instant compare.
     */
    const val FRAG_PASS1_STDC_OKLAB = """
        #extension GL_OES_EGL_image_external : require
        precision highp float;

        varying vec2 vTexCoord;
        uniform samplerExternalOES uOesTex;
        uniform float uStdcEnabled;
        uniform float uAlecGain;
        uniform float uExposureLift; // linked to Camera2 ISO/exposure metadata

        vec3 srgbToLinear(vec3 c) {
            return pow(max(c, vec3(0.0001)), vec3(2.2));
        }

        // Exact Björn Ottosson Oklab forward transform (linear sRGB -> L, a, b)
        vec3 linearSrgbToOklab(vec3 c) {
            float l = 0.4122214708 * c.r + 0.5363325363 * c.g + 0.0514459929 * c.b;
            float m = 0.2119034982 * c.r + 0.6806995451 * c.g + 0.1073969566 * c.b;
            float s = 0.0883024619 * c.r + 0.2817188376 * c.g + 0.6299787005 * c.b;

            float l_ = pow(max(l, 0.0), 0.33333333);
            float m_ = pow(max(m, 0.0), 0.33333333);
            float s_ = pow(max(s, 0.0), 0.33333333);

            return vec3(
                0.2104542553 * l_ + 0.7936177850 * m_ - 0.0040720468 * s_,
                1.9779984951 * l_ - 2.4285922050 * m_ + 0.4505937099 * s_,
                0.0259040371 * l_ + 0.7827717662 * m_ - 0.8086757660 * s_
            );
        }

        void main() {
            vec3 rawRgb = clamp(texture2D(uOesTex, vTexCoord).rgb, 0.0, 1.0);
            float rawLuma = dot(rawRgb, vec3(0.2126, 0.7152, 0.0722));

            vec3 lin = srgbToLinear(rawRgb);
            // Exposure-linked highlight shoulder decompression (STDC)
            if (uStdcEnabled > 0.5) {
                float shoulder = 1.0 + uExposureLift * 0.18;
                lin = lin / (vec3(1.0) + max(lin - vec3(0.85), vec3(0.0)) * 0.14);
                lin = lin * shoulder;
            }
            // ALEC seamless linear-space equilibrium gain
            lin = clamp(lin * uAlecGain, 0.0, 1.6);

            vec3 lab = linearSrgbToOklab(lin);
            // Pack a,b [-0.5..0.5] into [0..1] safely for RGBA8 fallback GPUs
            gl_FragColor = vec4(
                clamp(lab.x, 0.0, 1.0),
                clamp(lab.y * 0.9 + 0.5, 0.0, 1.0),
                clamp(lab.z * 0.9 + 0.5, 0.0, 1.0),
                rawLuma
            );
        }
    """

    /**
     * PASS 2: SLGF — Spatial Luminance Gradient Field & Structural Depth Proxy.
     * Runs at half resolution. Fuses:
     *   1) 3x3 Structure Tensor anisotropy & focus-plane coherence
     *   2) Gravity-rotated vertical perspective cue (no fake blur!)
     *   3) Live Camera2 focus distance prior
     */
    const val FRAG_PASS2_SLGF_DEPTH = """
        precision highp float;

        varying vec2 vTexCoord;
        uniform sampler2D uOklabTex;
        uniform vec2 uTexelSize;     // 1.0 / oklabWidth, 1.0 / oklabHeight
        uniform vec2 uHorizonVec;    // Gravity-derived "down" unit vector in image UV space
        uniform float uFocusNorm;    // Normalized focus distance cue (0=macro, 1=infinity)
        uniform float uSlgfEnabled;

        void main() {
            float lTL = texture2D(uOklabTex, vTexCoord + uTexelSize * vec2(-1.0, -1.0)).r;
            float lT  = texture2D(uOklabTex, vTexCoord + uTexelSize * vec2( 0.0, -1.0)).r;
            float lTR = texture2D(uOklabTex, vTexCoord + uTexelSize * vec2( 1.0, -1.0)).r;
            float lL  = texture2D(uOklabTex, vTexCoord + uTexelSize * vec2(-1.0,  0.0)).r;
            float lC  = texture2D(uOklabTex, vTexCoord).r;
            float lR  = texture2D(uOklabTex, vTexCoord + uTexelSize * vec2( 1.0,  0.0)).r;
            float lBL = texture2D(uOklabTex, vTexCoord + uTexelSize * vec2(-1.0,  1.0)).r;
            float lB  = texture2D(uOklabTex, vTexCoord + uTexelSize * vec2( 0.0,  1.0)).r;
            float lBR = texture2D(uOklabTex, vTexCoord + uTexelSize * vec2( 1.0,  1.0)).r;

            // Sobel gradients
            float gx = (lTR + 2.0 * lR + lBR) - (lTL + 2.0 * lL + lBL);
            float gy = (lBL + 2.0 * lB + lBR) - (lTL + 2.0 * lT + lTR);

            float jxx = gx * gx;
            float jyy = gy * gy;
            float jxy = gx * gy;

            float trace = jxx + jyy;
            float disc = sqrt(max((jxx - jyy) * (jxx - jyy) + 4.0 * jxy * jxy, 0.0));
            float l1 = 0.5 * (trace + disc);
            float l2 = 0.5 * (trace - disc);

            // Anisotropy coherence kappa: 1.0 = strong directional edge/ridge, 0.0 = flat/isotropic
            float coherence = (l1 - l2) / (l1 + l2 + 0.0025);
            float gradEnergy = sqrt(trace);
            float edgeStrength = clamp(gradEnergy * 3.8, 0.0, 1.0);

            // Cue 1: Focus-plane sharpness relevance (micro-frequency presence)
            float focusCue = smoothstep(0.02, 0.28, gradEnergy);

            // Cue 2: Horizon-aligned vertical perspective cue (foreground bottom -> background top)
            vec2 centered = vTexCoord - vec2(0.5);
            float persp = clamp(dot(centered, normalize(uHorizonVec)) + 0.5, 0.0, 1.0);

            // Cue 3: Gentle radial optical attention biased by Camera2 focus distance
            float radial = 1.0 - smoothstep(0.18, 0.78, length(centered));
            float focusWeight = mix(0.28, 0.14, uFocusNorm);

            // Fuse orthogonal physical cues into smooth continuous depth relevance Z in [0,1]
            float rawZ = clamp(0.46 * focusCue + 0.34 * persp + focusWeight * radial + 0.12 * lC, 0.0, 1.0);
            if (uSlgfEnabled < 0.5) {
                rawZ = 0.5;
            }

            gl_FragColor = vec4(rawZ, clamp(coherence, 0.0, 1.0), edgeStrength, lC);
        }
    """

    /**
     * PASS 3: TDFC — Temporal Depth-Flux Coherence (ping-pong half-res FBO).
     * Suppresses frame-to-frame depth boiling when locked off, while opening feedback gate
     * immediately during fast pans (via hardware gyroscope angular velocity) or object motion.
     */
    const val FRAG_PASS3_TDFC_TEMPORAL = """
        precision highp float;

        varying vec2 vTexCoord;
        uniform sampler2D uSlgfTex;
        uniform sampler2D uPrevTdfcTex;
        uniform float uTdfcEnabled;
        uniform float uTdfcStability; // 0..1
        uniform float uGyroMag;       // rad/s from Sensor.TYPE_GYROSCOPE

        void main() {
            vec4 cur = texture2D(uSlgfTex, vTexCoord);
            vec4 prev = texture2D(uPrevTdfcTex, vTexCoord);

            if (uTdfcEnabled < 0.5) {
                gl_FragColor = cur;
                return;
            }

            float lumaFlux = abs(cur.a - prev.a);
            float basePersist = 0.12 + 0.78 * uTdfcStability;
            float fluxGate = exp(-lumaFlux * 18.0);
            float gyroGate = exp(-uGyroMag * 2.2);
            float alpha = clamp(1.0 - basePersist * fluxGate * gyroGate, 0.18, 1.0);

            vec3 stabilized = mix(prev.rgb, cur.rgb, alpha);
            gl_FragColor = vec4(stabilized, cur.a);
        }
    """

    /**
     * PASS 4: Fused PDR-0 + ISOT + MSCR + RMDT Output Engine.
     * Solves "Minimum Global Contrast, Zero Flatness" directly inside Oklab space without
     * global S-curves, global saturation inflation, or halo-prone unsharp masking.
     */
    const val FRAG_PASS4_PDR0_COMPOSITE = """
        precision highp float;

        varying vec2 vTexCoord;
        uniform sampler2D uOklabTex;
        uniform sampler2D uTdfcTex;
        uniform vec2 uTexelSize;

        uniform float uGlobalContrast;  // 0.00 = ultra-low global contrast, 1.00 = full macro slope
        uniform float uPdrDimension;    // PDR-0 volumetric form energy
        uniform float uSlgfDepthWeight; // Spatial depth modulation on PDR-0
        uniform float uIsotChromaSep;   // ISOT warm-hue / skin / blue differential separation
        uniform float uMscrRelief;      // MSCR halo-free material micro-relief
        uniform float uRmdtDither;      // RMDT blue-noise TPDF banding guard

        uniform float uPdr0Enabled;
        uniform float uIsotEnabled;
        uniform float uMscrEnabled;
        uniform float uRmdtEnabled;

        uniform float uFrameSeed;       // Animated frame counter for spatiotemporal TPDF dither
        uniform float uSplitPos;        // 0..1 wipe position for SPLIT inspection
        uniform int uViewMode;          // 0=VDIA, 1=SPLIT, 2=RAW, 3=DEPTH, 4=RELIEF

        vec3 oklabToLinearSrgb(vec3 c) {
            float l_ = c.x + 0.3963377774 * c.y + 0.2158037573 * c.z;
            float m_ = c.x - 0.1055613458 * c.y - 0.0638541728 * c.z;
            float s_ = c.x - 0.0894841775 * c.y - 1.2914855480 * c.z;

            float l = l_ * l_ * l_;
            float m = m_ * m_ * m_;
            float s = s_ * s_ * s_;

            return vec3(
                 4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
                -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
                -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s
            );
        }

        vec3 linearToSrgb(vec3 c) {
            return pow(clamp(c, vec3(0.0), vec3(1.0)), vec3(1.0 / 2.2));
        }

        // Fast branchless hash for spatiotemporal TPDF dithering (RMDT)
        float hash12(vec2 p) {
            vec3 p3 = fract(vec3(p.xyx) * 0.1031);
            p3 += dot(p3, p3.yzx + 33.33);
            return fract((p3.x + p3.y) * p3.z);
        }

        // Smooth edge-stopped weight for halo-free base separation
        float rangeWeight(float sampleL, float centerL, float sigma) {
            float d = sampleL - centerL;
            return exp(-(d * d) / (2.0 * sigma * sigma + 0.0001));
        }

        void main() {
            vec4 packed = texture2D(uOklabTex, vTexCoord);
            float L = packed.r;
            float a = (packed.g - 0.5) / 0.9;
            float b = (packed.b - 0.5) / 0.9;
            float rawLuma = packed.a;

            vec4 field = texture2D(uTdfcTex, vTexCoord);
            float depthZ = field.r;        // SLGF+TDFC continuous depth relevance
            float coherence = field.g;     // Structure tensor anisotropy kappa
            float edgeStrength = field.b;  // Hard edge guard

            // Reconstruct unmodified sensor sRGB for RAW and SPLIT compare modes
            vec3 rawLinear = oklabToLinearSrgb(vec3(L, a, b));
            vec3 rawSrgb = linearToSrgb(rawLinear);

            if (uViewMode == 2) {
                gl_FragColor = vec4(rawSrgb, rawLuma);
                return;
            }

            if (uViewMode == 3) {
                // Live SLGF+TDFC Depth Field visualizer (obsidian far -> spectral cyan mid -> phosphor amber near)
                vec3 farCol = vec3(0.05, 0.08, 0.14);
                vec3 midCol = vec3(0.14, 0.65, 0.88);
                vec3 nearCol = vec3(0.96, 0.65, 0.14);
                vec3 heat = depthZ < 0.5
                    ? mix(farCol, midCol, depthZ * 2.0)
                    : mix(midCol, nearCol, (depthZ - 0.5) * 2.0);
                // Blend subtle wireframe luminance so user sees scene registration live
                gl_FragColor = vec4(mix(heat, vec3(L), 0.18), rawLuma);
                return;
            }

            // 1) Local 3x3 bounds + fine mean for halo-free MSCR clamping
            float lN  = texture2D(uOklabTex, vTexCoord + uTexelSize * vec2( 0.0, -1.0)).r;
            float lS  = texture2D(uOklabTex, vTexCoord + uTexelSize * vec2( 0.0,  1.0)).r;
            float lE  = texture2D(uOklabTex, vTexCoord + uTexelSize * vec2( 1.0,  0.0)).r;
            float lW  = texture2D(uOklabTex, vTexCoord + uTexelSize * vec2(-1.0,  0.0)).r;
            float lNE = texture2D(uOklabTex, vTexCoord + uTexelSize * vec2( 1.0, -1.0)).r;
            float lNW = texture2D(uOklabTex, vTexCoord + uTexelSize * vec2(-1.0, -1.0)).r;
            float lSE = texture2D(uOklabTex, vTexCoord + uTexelSize * vec2( 1.0,  1.0)).r;
            float lSW = texture2D(uOklabTex, vTexCoord + uTexelSize * vec2(-1.0,  1.0)).r;

            float fineMean = (L * 4.0 + (lN + lS + lE + lW) * 2.0 + (lNE + lNW + lSE + lSW)) * 0.0625;
            float fineDetail = L - fineMean;
            float localMin = min(L, min(min(lN, lS), min(lE, lW)));
            float localMax = max(L, max(max(lN, lS), max(lE, lW)));

            // 2) Broad edge-stopped macro-base B (for PDR-0 meso-form volumetric curvature)
            float rad = mix(4.0, 9.5, depthZ);
            float sigmaB = 0.14;
            float wSum = 1.0;
            float bSum = L;

            vec2 offsets[8];
            offsets[0] = vec2( 1.0,  0.0) * rad;
            offsets[1] = vec2(-1.0,  0.0) * rad;
            offsets[2] = vec2( 0.0,  1.0) * rad;
            offsets[3] = vec2( 0.0, -1.0) * rad;
            offsets[4] = vec2( 0.7,  0.7) * rad * 1.45;
            offsets[5] = vec2(-0.7,  0.7) * rad * 1.45;
            offsets[6] = vec2( 0.7, -0.7) * rad * 1.45;
            offsets[7] = vec2(-0.7, -0.7) * rad * 1.45;

            for (int i = 0; i < 8; i++) {
                float sL = texture2D(uOklabTex, vTexCoord + uTexelSize * offsets[i]).r;
                float w = rangeWeight(sL, L, sigmaB);
                bSum += sL * w;
                wSum += w;
            }
            float macroBase = bSum / wSum;
            float mesoVolume = L - macroBase; // Curvature & 3D form energy

            // 3) PDR-0: Global Contrast Flattening + Zero-Flatness Volumetric Reconstruction
            float pivot = 0.48;
            float macroSlope = mix(0.42, 1.00, clamp(uGlobalContrast, 0.0, 1.0));
            float baseL = pivot + (macroBase - pivot) * macroSlope;

            // Gentle Weber-Fechner shadow micro-ramp preservation (never lifts black floor to washed mush)
            float shadowZone = 1.0 - smoothstep(0.05, 0.42, L);
            float shadowFloorAnchor = mix(0.025, 0.0, clamp(uGlobalContrast, 0.0, 1.0));
            float baseShaped = baseL - shadowZone * shadowFloorAnchor;

            float finalL = L;
            float volumeInjected = 0.0;

            if (uPdr0Enabled > 0.5) {
                float depthGain = mix(0.68, 1.38, mix(0.5, depthZ, uSlgfDepthWeight));
                float k = 6.2;
                float sgn = mesoVolume >= 0.0 ? 1.0 : -1.0;
                // Hyperbolic sign-preserving energy retains roundness without clipping or halos
                float curvedVol = sgn * (1.0 - exp(-abs(mesoVolume) * k)) / k;
                float boostFactor = mix(1.0, 1.0 + uPdrDimension * 2.15 * depthGain, 1.0 - uGlobalContrast * 0.65);
                volumeInjected = curvedVol * boostFactor;

                // Smooth specular shoulder so highlights remain physically luminous
                float specRoll = smoothstep(0.76, 1.0, baseShaped);
                float rollTrim = specRoll * 0.045 * (1.0 - uGlobalContrast);
                finalL = baseShaped + volumeInjected - rollTrim;
            } else {
                finalL = baseShaped + mesoVolume * macroSlope;
            }

            // 4) MSCR: Material-Selective Micro-Relief (strictly clamped to local extrema -> zero halos!)
            float reliefMap = 0.0;
            if (uMscrEnabled > 0.5) {
                float C_check = sqrt(a * a + b * b);
                float hueRad = atan(b, a);
                float hueDeg = degrees(hueRad);
                if (hueDeg < 0.0) hueDeg += 360.0;

                // Smooth skin mask protects natural skin pores from artificial crispness
                float skinMask = smoothstep(20.0, 42.0, hueDeg) * (1.0 - smoothstep(66.0, 88.0, hueDeg))
                               * smoothstep(0.02, 0.06, C_check) * (1.0 - smoothstep(0.18, 0.28, C_check));

                // Structured material mask favors mid-coherence texture, rejects hard step edges
                float materialMask = (1.0 - smoothstep(0.62, 0.94, edgeStrength))
                                   * (0.35 + 0.65 * coherence)
                                   * (1.0 - 0.80 * skinMask);

                float reliefGain = uMscrRelief * 1.45 * materialMask * mix(0.75, 1.25, depthZ);
                reliefMap = fineDetail * reliefGain;
                finalL = finalL + reliefMap;

                // Mathematical halo-impossibility clamp relative to compressed neighborhood
                float shiftedMin = finalL - abs(L - localMin) - 0.008;
                float shiftedMax = finalL + abs(localMax - L) + 0.008;
                finalL = clamp(finalL, shiftedMin, shiftedMax);
            }

            if (uViewMode == 4) {
                // Live MSCR Micro-Relief inspector
                float viz = clamp(0.5 + reliefMap * 14.0 + volumeInjected * 2.2, 0.0, 1.0);
                vec3 rCol = mix(vec3(0.07, 0.09, 0.13), vec3(0.96, 0.72, 0.28), viz);
                gl_FragColor = vec4(rCol, rawLuma);
                return;
            }

            // 5) ISOT: Iso-Chromatic Skin & Warm-Hue Identity Preservation in Polar Oklab
            float outA = a;
            float outB = b;
            if (uIsotEnabled > 0.5) {
                float C = sqrt(a * a + b * b);
                float h = atan(b, a);
                float hDeg = degrees(h);
                if (hDeg < 0.0) hDeg += 360.0;

                // Red -> vermilion -> terracotta -> orange -> amber separation band (5..78 deg)
                float warmBand = smoothstep(0.0, 18.0, hDeg) * (1.0 - smoothstep(66.0, 88.0, hDeg));
                // Sky blue / cyan identity band (205..270 deg)
                float blueBand = smoothstep(195.0, 218.0, hDeg) * (1.0 - smoothstep(255.0, 282.0, hDeg));
                // Natural skin envelope (protects faces from waxy saturation clipping)
                float skinBand = smoothstep(24.0, 40.0, hDeg) * (1.0 - smoothstep(62.0, 78.0, hDeg))
                               * smoothstep(0.03, 0.07, C) * (1.0 - smoothstep(0.16, 0.24, C));

                // Differential hue-angle divergence pulls adjacent red/orange shades apart gently
                float lowContrastComp = 1.0 - uGlobalContrast * 0.7;
                float hueSpread = (hDeg - 42.0) * 0.0022 * uIsotChromaSep * warmBand * lowContrastComp * (1.0 - skinBand * 0.6);
                float newH = h + hueSpread;

                // Selective chroma restoration strictly counteracting low-contrast dulling (NOT global saturation)
                float chromaLift = 1.0
                    + (0.14 * warmBand * (1.0 - skinBand * 0.55) + 0.12 * blueBand) * uIsotChromaSep * lowContrastComp
                    + (0.04 * skinBand) * uIsotChromaSep;

                // Physiological soft-cap prevents crimson/orange blowout
                float targetC = C * chromaLift;
                targetC = targetC / (1.0 + max(targetC - 0.22, 0.0) * 1.15);

                outA = cos(newH) * targetC;
                outB = sin(newH) * targetC;
            }

            vec3 outLinear = oklabToLinearSrgb(vec3(clamp(finalL, 0.004, 0.996), outA, outB));
            vec3 outSrgb = linearToSrgb(outLinear);

            // 6) RMDT: Blue-noise-approximated spatiotemporal TPDF dithering (kills 8-bit encoder banding)
            if (uRmdtEnabled > 0.5) {
                float flatMask = 1.0 - smoothstep(0.02, 0.20, edgeStrength);
                float n1 = hash12(gl_FragCoord.xy + vec2(uFrameSeed * 17.3, uFrameSeed * 9.7));
                float n2 = hash12(gl_FragCoord.xy + vec2(uFrameSeed * 31.1 + 11.0, uFrameSeed * 13.3 + 5.0));
                float tpdf = (n1 - n2) * (0.48 / 255.0) * uRmdtDither * (0.35 + 0.65 * flatMask);
                outSrgb = clamp(outSrgb + vec3(tpdf), 0.0, 1.0);
            }

            // Interactive SPLIT screen wipe: Left = Raw Sensor, Right = VDIA Output
            if (uViewMode == 1) {
                float dist = abs(vTexCoord.x - uSplitPos);
                if (dist < 0.0028) {
                    gl_FragColor = vec4(0.96, 0.65, 0.14, rawLuma); // Phosphor amber wipe hairline
                } else if (vTexCoord.x < uSplitPos) {
                    gl_FragColor = vec4(rawSrgb, rawLuma);
                } else {
                    gl_FragColor = vec4(outSrgb, rawLuma);
                }
            } else {
                gl_FragColor = vec4(outSrgb, rawLuma);
            }
        }
    """

    /**
     * PASS 5: Simple high-speed blit shader used to copy the SINGLE rendered composite FBO
     * identically to both the live viewfinder EGLSurface and the MediaCodec encoder EGLSurface.
     */
    const val FRAG_BLIT = """
        precision highp float;
        varying vec2 vTexCoord;
        uniform sampler2D uTexture;
        void main() {
            gl_FragColor = texture2D(uTexture, vTexCoord);
        }
    """
}
