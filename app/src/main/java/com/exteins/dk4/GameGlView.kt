package com.exteins.dk4

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Hardware-accelerated OpenGL ES 2.0 game viewport with real-time GPU upscaling shaders:
 *  - Mode 0: Sharp Nearest (1999 Original Pixels)
 *  - Mode 1: Smooth Bilinear
 *  - Mode 2: CAS Contrast Adaptive Sharpening (Zero-ringing watercolor & text clarity)
 *  - Mode 3: Smart Edge-Directed HD (Diagonal staircase smoothing + local contrast clarity)
 * Plus optional Vivid Color tone-mapping, Scene Atmosphere tint/vignette, and native-res virtual cursor.
 */
class GameGlView(context: Context) : GLSurfaceView(context), GLSurfaceView.Renderer {

    companion object {
        const val MOOD_NONE = 0
        const val MOOD_OCEAN = 1
        const val MOOD_PORT = 2
        const val MOOD_BATTLE = 3

        private const val VERT_SHADER = """
            attribute vec2 aPos;
            attribute vec2 aUv;
            varying vec2 vUv;
            void main() {
                vUv = aUv;
                gl_Position = vec4(aPos, 0.0, 1.0);
            }
        """

        private const val FRAG_SHADER = """
            precision highp float;
            uniform sampler2D uTex;
            uniform vec2 uTexSize;
            uniform int uShaderMode;
            uniform float uVivid;
            uniform int uMood;
            uniform float uShowCursor;
            uniform vec2 uCursorUv;
            uniform float uCursorPressed;
            varying vec2 vUv;

            float luma(vec3 c) {
                return dot(c, vec3(0.299, 0.587, 0.114));
            }

            vec3 sampleCas(vec2 uv, vec2 px) {
                vec3 c = texture2D(uTex, uv).rgb;
                vec3 n = texture2D(uTex, uv + vec2(0.0, -px.y)).rgb;
                vec3 s = texture2D(uTex, uv + vec2(0.0,  px.y)).rgb;
                vec3 w = texture2D(uTex, uv + vec2(-px.x, 0.0)).rgb;
                vec3 e = texture2D(uTex, uv + vec2( px.x, 0.0)).rgb;

                vec3 mn = min(c, min(min(n, s), min(w, e)));
                vec3 mx = max(c, max(max(n, s), max(w, e)));
                vec3 invMx = 1.0 / max(mx, vec3(0.001));
                vec3 amp = clamp(min(mn, 2.0 - mx) * invMx, 0.0, 1.0);
                amp = sqrt(amp);
                vec3 weight = amp * (-0.165);
                vec3 sharp = (c + (n + s + w + e) * weight) / (1.0 + 4.0 * weight);
                return clamp(sharp, mn, mx);
            }

            vec3 sampleSmartHd(vec2 uv, vec2 px) {
                vec2 texel = uv * uTexSize - 0.5;
                vec2 f = fract(texel);
                vec2 base = (floor(texel) + 0.5) * px;

                vec3 tl = texture2D(uTex, base).rgb;
                vec3 tr = texture2D(uTex, base + vec2(px.x, 0.0)).rgb;
                vec3 bl = texture2D(uTex, base + vec2(0.0, px.y)).rgb;
                vec3 br = texture2D(uTex, base + vec2(px.x, px.y)).rgb;

                // Edge-directed diagonal smoothing (softens staircases while preserving crisp text edges)
                float d1 = abs(luma(tl) - luma(br));
                float d2 = abs(luma(tr) - luma(bl));
                float edgeDiff = abs(d1 - d2);

                vec3 bil = mix(mix(tl, tr, f.x), mix(bl, br, f.x), f.y);
                vec3 diagBlend = (d1 < d2) ? mix(tl, br, 0.5 * (f.x + f.y))
                                           : mix(tr, bl, 0.5 * ((1.0 - f.x) + f.y));
                vec3 smoothed = mix(bil, diagBlend, clamp(edgeDiff * 2.2, 0.0, 0.65));

                // Apply subtle CAS micro-sharpening to keep watercolor & fonts crisp
                vec3 cas = sampleCas(uv, px);
                return mix(smoothed, cas, 0.45);
            }

            void main() {
                vec2 px = 1.0 / uTexSize;
                vec3 col;
                if (uShaderMode == 2) {
                    col = sampleCas(vUv, px);
                } else if (uShaderMode == 3) {
                    col = sampleSmartHd(vUv, px);
                } else {
                    col = texture2D(uTex, vUv).rgb;
                }

                // Optional Vivid Color & Watercolor Micro-Contrast
                if (uVivid > 0.5) {
                    float g = luma(col);
                    col = mix(vec3(g), col, 1.14);
                    // Gentle S-curve contrast without crushing blacks or blowing highlights
                    col = clamp((col - 0.5) * 1.05 + 0.5, 0.0, 1.0);
                }

                // Optional Dynamic Scene Atmosphere (subtle & non-intrusive)
                if (uMood == 1) {
                    // Ocean: slight crisp azure clarity
                    col *= vec3(0.985, 1.005, 1.025);
                } else if (uMood == 2) {
                    // Port: warm golden harbor glow
                    col *= vec3(1.025, 1.005, 0.97);
                } else if (uMood == 3) {
                    // Battle: subtle dramatic crimson vignette near screen edges
                    vec2 d = vUv - 0.5;
                    float vig = smoothstep(0.32, 0.78, length(d));
                    col = mix(col, col * vec3(1.06, 0.78, 0.74), vig * 0.42);
                }

                // Crisp native-resolution Virtual Cursor overlay
                if (uShowCursor > 0.5) {
                    vec2 diff = (vUv - uCursorUv) * uTexSize;
                    float dist = length(diff);
                    if (dist < 7.5 && dist > 4.5) {
                        vec3 ringCol = (uCursorPressed > 0.5) ? vec3(1.0, 0.82, 0.25) : vec3(0.96, 0.98, 1.0);
                        col = mix(col, ringCol, 0.9);
                    } else if (dist < 1.8) {
                        col = vec3(1.0, 0.9, 0.35);
                    }
                }

                gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
            }
        """
    }

    private val frameLock = Any()
    private var frameBitmap: Bitmap? = null
    private var frameDirty = false
    private var texAllocatedW = 0
    private var texAllocatedH = 0
    private var lastAppliedFilter = -1

    @Volatile var drawLeft = 0f; private set
    @Volatile var drawTop = 0f; private set
    @Volatile var drawWidth = 0f; private set
    @Volatile var drawHeight = 0f; private set

    @Volatile var shaderMode: Int = RemasterConfig.SHADER_CAS_SHARP
    @Volatile var vividColorEnabled: Boolean = true
    @Volatile var sceneAtmosphereEnabled: Boolean = true
    @Volatile var sceneMood: Int = MOOD_NONE
    @Volatile var showCursor: Boolean = false
    @Volatile var cursorX: Float = 320f
    @Volatile var cursorY: Float = 240f
    @Volatile var cursorPressed: Boolean = false

    private var viewW = 1
    private var viewH = 1
    private var fbW = 640
    private var fbH = 480

    private var program = 0
    private var texId = 0
    private var aPosLoc = 0
    private var aUvLoc = 0
    private var uTexLoc = 0
    private var uTexSizeLoc = 0
    private var uShaderModeLoc = 0
    private var uVividLoc = 0
    private var uMoodLoc = 0
    private var uShowCursorLoc = 0
    private var uCursorUvLoc = 0
    private var uCursorPressedLoc = 0

    private val quadBuf: FloatBuffer = ByteBuffer.allocateDirect(4 * 4 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            // x, y, u, v (triangle strip)
            put(
                floatArrayOf(
                    -1f, -1f, 0f, 1f,
                    1f, -1f, 1f, 1f,
                    -1f, 1f, 0f, 0f,
                    1f, 1f, 1f, 0f
                )
            )
            position(0)
        }

    init {
        setEGLContextClientVersion(2)
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    /** Called from DK4GameLoop thread to upload the latest native framebuffer and schedule a GPU redraw. */
    fun updateFrameFromNative(): Boolean {
        val fw = NativeBridge.nativeGetFbWidth().coerceAtLeast(1)
        val fh = NativeBridge.nativeGetFbHeight().coerceAtLeast(1)
        synchronized(frameLock) {
            var bmp = frameBitmap
            if (bmp == null || bmp.width != fw || bmp.height != fh) {
                bmp?.recycle()
                bmp = Bitmap.createBitmap(fw, fh, Bitmap.Config.ARGB_8888)
                frameBitmap = bmp
            }
            if (!NativeBridge.nativeBlitToBitmap(bmp)) return false
            fbW = fw
            fbH = fh
            frameDirty = true
        }
        requestRender()
        return true
    }

    fun releaseBitmap() {
        synchronized(frameLock) {
            frameBitmap?.recycle()
            frameBitmap = null
            frameDirty = false
        }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, VERT_SHADER)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAG_SHADER)
        program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)

        aPosLoc = GLES20.glGetAttribLocation(program, "aPos")
        aUvLoc = GLES20.glGetAttribLocation(program, "aUv")
        uTexLoc = GLES20.glGetUniformLocation(program, "uTex")
        uTexSizeLoc = GLES20.glGetUniformLocation(program, "uTexSize")
        uShaderModeLoc = GLES20.glGetUniformLocation(program, "uShaderMode")
        uVividLoc = GLES20.glGetUniformLocation(program, "uVivid")
        uMoodLoc = GLES20.glGetUniformLocation(program, "uMood")
        uShowCursorLoc = GLES20.glGetUniformLocation(program, "uShowCursor")
        uCursorUvLoc = GLES20.glGetUniformLocation(program, "uCursorUv")
        uCursorPressedLoc = GLES20.glGetUniformLocation(program, "uCursorPressed")

        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        texId = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        texAllocatedW = 0
        texAllocatedH = 0
        lastAppliedFilter = -1
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewW = width.coerceAtLeast(1)
        viewH = height.coerceAtLeast(1)
        recomputeViewport()
        requestRender()
    }

    private fun recomputeViewport() {
        val cw = viewW.toFloat()
        val ch = viewH.toFloat()
        val fw = fbW.toFloat().coerceAtLeast(1f)
        val fh = fbH.toFloat().coerceAtLeast(1f)
        val scale = minOf(cw / fw, ch / fh)
        val dw = fw * scale
        val dh = fh * scale
        val left = (cw - dw) * 0.5f
        val top = if (cw < ch) {
            (42f * resources.displayMetrics.density).coerceAtMost((ch - dh).coerceAtLeast(0f))
        } else {
            (ch - dh) * 0.5f
        }
        drawLeft = left
        drawTop = top
        drawWidth = dw
        drawHeight = dh
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glViewport(0, 0, viewW, viewH)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        var uploaded = false
        synchronized(frameLock) {
            val bmp = frameBitmap
            if (bmp != null && !bmp.isRecycled) {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
                if (frameDirty || texAllocatedW != bmp.width || texAllocatedH != bmp.height) {
                    if (texAllocatedW != bmp.width || texAllocatedH != bmp.height) {
                        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
                        texAllocatedW = bmp.width
                        texAllocatedH = bmp.height
                        recomputeViewport()
                    } else {
                        GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bmp)
                    }
                    frameDirty = false
                }
                uploaded = (texAllocatedW > 0 && texAllocatedH > 0)
            }
        }
        if (!uploaded) return

        val mode = shaderMode
        val desiredFilter = if (mode == RemasterConfig.SHADER_NEAREST) GLES20.GL_NEAREST else GLES20.GL_LINEAR
        if (desiredFilter != lastAppliedFilter) {
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, desiredFilter)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, desiredFilter)
            lastAppliedFilter = desiredFilter
        }

        // Convert top-down screen rect (drawLeft, drawTop, drawWidth, drawHeight) to OpenGL bottom-up glViewport
        val glX = drawLeft.toInt()
        val glY = (viewH - (drawTop + drawHeight)).toInt()
        val glW = drawWidth.toInt().coerceAtLeast(1)
        val glH = drawHeight.toInt().coerceAtLeast(1)
        GLES20.glViewport(glX, glY, glW, glH)

        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glUniform1i(uTexLoc, 0)
        GLES20.glUniform2f(uTexSizeLoc, texAllocatedW.toFloat(), texAllocatedH.toFloat())
        GLES20.glUniform1i(uShaderModeLoc, mode)
        GLES20.glUniform1f(uVividLoc, if (vividColorEnabled) 1f else 0f)
        GLES20.glUniform1i(uMoodLoc, if (sceneAtmosphereEnabled) sceneMood else MOOD_NONE)
        GLES20.glUniform1f(uShowCursorLoc, if (showCursor) 1f else 0f)
        GLES20.glUniform2f(
            uCursorUvLoc,
            (cursorX / texAllocatedW.toFloat()).coerceIn(0f, 1f),
            (cursorY / texAllocatedH.toFloat()).coerceIn(0f, 1f)
        )
        GLES20.glUniform1f(uCursorPressedLoc, if (cursorPressed) 1f else 0f)

        quadBuf.position(0)
        GLES20.glEnableVertexAttribArray(aPosLoc)
        GLES20.glVertexAttribPointer(aPosLoc, 2, GLES20.GL_FLOAT, false, 16, quadBuf)

        quadBuf.position(2)
        GLES20.glEnableVertexAttribArray(aUvLoc)
        GLES20.glVertexAttribPointer(aUvLoc, 2, GLES20.GL_FLOAT, false, 16, quadBuf)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aPosLoc)
        GLES20.glDisableVertexAttribArray(aUvLoc)
    }

    private fun compileShader(type: Int, src: String): Int {
        val id = GLES20.glCreateShader(type)
        GLES20.glShaderSource(id, src)
        GLES20.glCompileShader(id)
        return id
    }
}
