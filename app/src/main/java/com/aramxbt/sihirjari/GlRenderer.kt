package com.aramxbt.sihirjari

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private const val TAG = "SihirJariGL"

private fun directFloatBuffer(capacityFloats: Int): FloatBuffer {
    val bb = ByteBuffer.allocateDirect(capacityFloats * 4)
    bb.order(ByteOrder.nativeOrder())
    return bb.asFloatBuffer()
}

private fun floatBufferOf(data: FloatArray): FloatBuffer {
    val fb = directFloatBuffer(data.size)
    fb.put(data)
    fb.position(0)
    return fb
}

private fun shortBufferOf(data: ShortArray): ShortBuffer {
    val bb = ByteBuffer.allocateDirect(data.size * 2)
    bb.order(ByteOrder.nativeOrder())
    val sb = bb.asShortBuffer()
    sb.put(data)
    sb.position(0)
    return sb
}

// ---------------------------------------------------------------- shaders

private class GlProgram(vertexSrc: String, fragmentSrc: String) {
    val id: Int

    init {
        val vs = compile(GLES20.GL_VERTEX_SHADER, vertexSrc, "vertex")
        val fs = compile(GLES20.GL_FRAGMENT_SHADER, fragmentSrc, "fragment")
        id = GLES20.glCreateProgram()
        GLES20.glAttachShader(id, vs)
        GLES20.glAttachShader(id, fs)
        GLES20.glLinkProgram(id)
        val status = IntArray(1)
        GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) Log.e(TAG, "program link failed: " + GLES20.glGetProgramInfoLog(id))
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
    }

    private fun compile(type: Int, src: String, label: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val status = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) Log.e(TAG, "$label shader failed: " + GLES20.glGetShaderInfoLog(s))
        return s
    }

    fun use() = GLES20.glUseProgram(id)
    fun attrib(name: String) = GLES20.glGetAttribLocation(id, name)
    fun uniform(name: String) = GLES20.glGetUniformLocation(id, name)
}

private const val LIT_VERT = """
uniform mat4 uMVP;
uniform mat4 uMV;
attribute vec4 aPos;
attribute vec3 aNormal;
varying float vLight;
varying float vViewZ;
void main() {
  vec4 mv = uMV * aPos;
  vec3 n = normalize(mat3(uMV) * aNormal);
  vec3 ld = normalize(vec3(0.25, 0.85, 0.45));
  vLight = 0.42 + 0.58 * max(dot(n, ld), 0.0);
  vViewZ = -mv.z;
  gl_Position = uMVP * aPos;
}
"""

private const val LIT_FRAG = """
precision mediump float;
uniform vec3 uColor;
uniform vec3 uTint;
uniform vec3 uFogColor;
varying float vLight;
varying float vViewZ;
void main() {
  vec3 c = uColor * vLight * uTint;
  float f = smoothstep(16.0, 55.0, vViewZ);
  gl_FragColor = vec4(mix(c, uFogColor, f), 1.0);
}
"""

private const val UNLIT_VERT = """
uniform mat4 uMVP;
uniform mat4 uMV;
uniform float uPointScale;
attribute vec4 aPos;
attribute vec4 aColor;
attribute float aSize;
varying vec4 vColor;
varying float vViewZ;
void main() {
  vec4 mv = uMV * aPos;
  vColor = aColor;
  vViewZ = -mv.z;
  gl_Position = uMVP * aPos;
  gl_PointSize = aSize * uPointScale / max(2.0, -mv.z);
}
"""

private const val UNLIT_FRAG = """
precision mediump float;
uniform float uAlpha;
uniform float uUseFog;
uniform vec3 uFogColor;
varying vec4 vColor;
varying float vViewZ;
void main() {
  vec3 c = vColor.rgb;
  float f = smoothstep(16.0, 55.0, vViewZ) * uUseFog;
  c = mix(c, uFogColor, f);
  gl_FragColor = vec4(c, vColor.a * uAlpha);
}
"""

// ---------------------------------------------------------------- meshes

private class Mesh(
    val positions: FloatBuffer,
    val normals: FloatBuffer?,
    val colors: FloatBuffer?,
    val indices: ShortBuffer?,
    val count: Int
)

private object Meshes {

    fun boxLit(): Mesh {
        val p = floatArrayOf(
            // +X
            0.5f, -0.5f, 0.5f, 0.5f, -0.5f, -0.5f, 0.5f, 0.5f, -0.5f, 0.5f, 0.5f, 0.5f,
            // -X
            -0.5f, -0.5f, -0.5f, -0.5f, -0.5f, 0.5f, -0.5f, 0.5f, 0.5f, -0.5f, 0.5f, -0.5f,
            // +Y
            -0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, -0.5f, -0.5f, 0.5f, -0.5f,
            // -Y
            -0.5f, -0.5f, -0.5f, 0.5f, -0.5f, -0.5f, 0.5f, -0.5f, 0.5f, -0.5f, -0.5f, 0.5f,
            // +Z
            -0.5f, -0.5f, 0.5f, 0.5f, -0.5f, 0.5f, 0.5f, 0.5f, 0.5f, -0.5f, 0.5f, 0.5f,
            // -Z
            0.5f, -0.5f, -0.5f, -0.5f, -0.5f, -0.5f, -0.5f, 0.5f, -0.5f, 0.5f, 0.5f, -0.5f
        )
        val n = FloatArray(24 * 3)
        val faceN = arrayOf(
            floatArrayOf(1f, 0f, 0f), floatArrayOf(-1f, 0f, 0f),
            floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, -1f, 0f),
            floatArrayOf(0f, 0f, 1f), floatArrayOf(0f, 0f, -1f)
        )
        for (f in 0 until 6) for (v in 0 until 4) {
            n[(f * 4 + v) * 3] = faceN[f][0]
            n[(f * 4 + v) * 3 + 1] = faceN[f][1]
            n[(f * 4 + v) * 3 + 2] = faceN[f][2]
        }
        val idx = ShortArray(36)
        for (f in 0 until 6) {
            val b = f * 4
            idx[f * 6] = b.toShort()
            idx[f * 6 + 1] = (b + 1).toShort()
            idx[f * 6 + 2] = (b + 2).toShort()
            idx[f * 6 + 3] = b.toShort()
            idx[f * 6 + 4] = (b + 2).toShort()
            idx[f * 6 + 5] = (b + 3).toShort()
        }
        return Mesh(floatBufferOf(p), floatBufferOf(n), null, shortBufferOf(idx), idx.size)
    }

    fun boxUnlit(r: Float, g: Float, b: Float, a: Float): Mesh {
        val lit = boxLit()
        val cols = FloatArray(24 * 4)
        for (i in 0 until 24) {
            cols[i * 4] = r; cols[i * 4 + 1] = g; cols[i * 4 + 2] = b; cols[i * 4 + 3] = a
        }
        return Mesh(lit.positions, null, floatBufferOf(cols), lit.indices, lit.count)
    }

    /** Cone: base radius 0.5 at y=0, apex at y=1. Triangle soup with normals. */
    fun coneLit(): Mesh {
        val seg = 10
        val pos = ArrayList<Float>()
        val nor = ArrayList<Float>()
        fun tri(
            ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float,
            cx: Float, cy: Float, cz: Float, nx: Float, ny: Float, nz: Float
        ) {
            pos.addAll(listOf(ax, ay, az, bx, by, bz, cx, cy, cz))
            repeat(3) { nor.addAll(listOf(nx, ny, nz)) }
        }
        for (i in 0 until seg) {
            val a0 = (i.toFloat() / seg) * Math.PI * 2.0
            val a1 = ((i + 1).toFloat() / seg) * Math.PI * 2.0
            val x0 = (cos(a0) * 0.5).toFloat(); val z0 = (sin(a0) * 0.5).toFloat()
            val x1 = (cos(a1) * 0.5).toFloat(); val z1 = (sin(a1) * 0.5).toFloat()
            val mx = (x0 + x1) / 2f; val mz = (z0 + z1) / 2f
            val ml = kotlin.math.hypot(mx, mz).coerceAtLeast(1e-4f)
            val nx = mx / ml * 0.82f; val nz = mz / ml * 0.82f
            // side: base0 -> base1 -> apex (outward winding seen from outside)
            tri(x0, 0f, z0, 0f, 1f, 0f, x1, 0f, z1, nx, 0.45f, nz)
            // base disc: centre -> base1 -> base0 (facing down)
            tri(0f, 0f, 0f, x1, 0f, z1, x0, 0f, z0, 0f, -1f, 0f)
        }
        return Mesh(
            floatBufferOf(pos.toFloatArray()), floatBufferOf(nor.toFloatArray()),
            null, null, pos.size / 3
        )
    }

    /** Lat-long sphere, radius 1, with normals and a baked colour. */
    fun sphere(r: Float, g: Float, b: Float, a: Float): Mesh {
        val rings = 9
        val sectors = 14
        val pos = ArrayList<Float>()
        val nor = ArrayList<Float>()
        val col = ArrayList<Float>()
        for (i in 0..rings) {
            val phi = -Math.PI / 2.0 + Math.PI * i / rings
            val y = sin(phi).toFloat()
            val rad = cos(phi).toFloat()
            for (j in 0..sectors) {
                val theta = Math.PI * 2.0 * j / sectors
                val x = (rad * cos(theta)).toFloat()
                val z = (rad * sin(theta)).toFloat()
                pos.addAll(listOf(x, y, z))
                nor.addAll(listOf(x, y, z))
                col.addAll(listOf(r, g, b, a))
            }
        }
        val idx = ArrayList<Short>()
        val cols = sectors + 1
        for (i in 0 until rings) {
            for (j in 0 until sectors) {
                val q0 = i * cols + j
                val q1 = q0 + 1
                val q2 = q0 + cols
                val q3 = q2 + 1
                idx.addAll(
                    listOf(
                        q0.toShort(), q2.toShort(), q1.toShort(),
                        q1.toShort(), q2.toShort(), q3.toShort()
                    )
                )
            }
        }
        return Mesh(
            floatBufferOf(pos.toFloatArray()), floatBufferOf(nor.toFloatArray()),
            floatBufferOf(col.toFloatArray()), shortBufferOf(idx.toShortArray()), idx.size
        )
    }

    fun ground(): Mesh {
        val p = floatArrayOf(
            -45f, 0f, 6f, 45f, 0f, 6f, 45f, 0f, -80f, -45f, 0f, -80f
        )
        val n = floatArrayOf(0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f)
        val idx = shortArrayOf(0, 1, 2, 0, 2, 3)
        return Mesh(floatBufferOf(p), floatBufferOf(n), null, shortBufferOf(idx), idx.size)
    }

    /** Clip-space quad for the fullscreen flash. */
    fun clipQuad(r: Float, g: Float, b: Float): Mesh {
        val p = floatArrayOf(-1f, -1f, 0f, 1f, -1f, 0f, 1f, 1f, 0f, -1f, 1f, 0f)
        val c = FloatArray(16) { i -> if (i % 4 == 3) 1f else floatArrayOf(r, g, b)[i % 4] }
        val idx = shortArrayOf(0, 1, 2, 0, 2, 3)
        return Mesh(floatBufferOf(p), null, floatBufferOf(c), shortBufferOf(idx), idx.size)
    }

    /** Line segments from position/color arrays (GL_LINES). */
    fun lines(positions: FloatArray, colors: FloatArray): Mesh {
        return Mesh(
            floatBufferOf(positions), null, floatBufferOf(colors),
            null, positions.size / 3
        )
    }
}

private class DynPoints(private val capacity: Int) {
    val pos: FloatBuffer = directFloatBuffer(capacity * 3)
    val col: FloatBuffer = directFloatBuffer(capacity * 4)
    val size: FloatBuffer = directFloatBuffer(capacity)
    var count = 0
        private set

    fun begin() {
        pos.clear(); col.clear(); size.clear(); count = 0
    }

    fun add(x: Float, y: Float, z: Float, r: Float, g: Float, b: Float, a: Float, s: Float) {
        if (count >= capacity) return
        pos.put(x); pos.put(y); pos.put(z)
        col.put(r); col.put(g); col.put(b); col.put(a)
        size.put(s)
        count++
    }

    fun finish() {
        pos.flip(); col.flip(); size.flip()
    }
}

private class DynLines(private val capacityVerts: Int) {
    val pos: FloatBuffer = directFloatBuffer(capacityVerts * 3)
    val col: FloatBuffer = directFloatBuffer(capacityVerts * 4)
    var count = 0
        private set

    fun begin() {
        pos.clear(); col.clear(); count = 0
    }

    fun vert(x: Float, y: Float, z: Float, r: Float, g: Float, b: Float, a: Float) {
        if (count >= capacityVerts) return
        pos.put(x); pos.put(y); pos.put(z)
        col.put(r); col.put(g); col.put(b); col.put(a)
        count++
    }

    fun finish() {
        pos.flip(); col.flip()
    }
}

// ---------------------------------------------------------------- renderer

class GameRenderer(private val game: Game) : GLSurfaceView.Renderer {

    var onEvents: ((List<GameEvent>) -> Unit)? = null
    var onHud: ((Game.HudSnap) -> Unit)? = null

    private lateinit var lit: GlProgram
    private lateinit var unlit: GlProgram
    private var litPos = -1
    private var litNor = -1
    private var litMVP = -1
    private var litMV = -1
    private var litColor = -1
    private var litTint = -1
    private var litFog = -1
    private var unPos = -1
    private var unCol = -1
    private var unSize = -1
    private var unMVP = -1
    private var unMV = -1
    private var unPointScale = -1
    private var unAlpha = -1
    private var unFogColor = -1
    private var unUseFog = -1

    private lateinit var boxLit: Mesh
    private lateinit var coneLit: Mesh
    private lateinit var groundMesh: Mesh
    private lateinit var moonMesh: Mesh
    private lateinit var moonGlowMesh: Mesh
    private lateinit var fireballMesh: Mesh
    private lateinit var fireCoreMesh: Mesh
    private lateinit var fireGlowMesh: Mesh
    private lateinit var flashQuad: Mesh
    private lateinit var freezeQuad: Mesh
    private lateinit var runeLines: Mesh
    private lateinit var stars: DynPoints
    private val eyeMeshes = HashMap<Int, Mesh>()
    private val particles = DynPoints(1024)
    private val boltLines = DynLines(4096)

    private val projM = FloatArray(16)
    private val viewM = FloatArray(16)
    private val mvM = FloatArray(16)
    private val mvpM = FloatArray(16)
    private val modelM = FloatArray(16)
    private val tmpM = FloatArray(16)
    private val identM = FloatArray(16)

    private var viewWidth = 1
    private var viewHeight = 1
    private var lastNanos = 0L

    private val fog = floatArrayOf(0.024f, 0.031f, 0.102f)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        lit = GlProgram(LIT_VERT, LIT_FRAG)
        unlit = GlProgram(UNLIT_VERT, UNLIT_FRAG)
        litPos = lit.attrib("aPos"); litNor = lit.attrib("aNormal")
        litMVP = lit.uniform("uMVP"); litMV = lit.uniform("uMV")
        litColor = lit.uniform("uColor"); litTint = lit.uniform("uTint"); litFog = lit.uniform("uFogColor")
        unPos = unlit.attrib("aPos"); unCol = unlit.attrib("aColor"); unSize = unlit.attrib("aSize")
        unMVP = unlit.uniform("uMVP"); unMV = unlit.uniform("uMV")
        unPointScale = unlit.uniform("uPointScale")
        unAlpha = unlit.uniform("uAlpha"); unFogColor = unlit.uniform("uFogColor")
        unUseFog = unlit.uniform("uUseFog")

        boxLit = Meshes.boxLit()
        coneLit = Meshes.coneLit()
        groundMesh = Meshes.ground()
        moonMesh = Meshes.sphere(0.91f, 0.92f, 0.80f, 1f)
        moonGlowMesh = Meshes.sphere(0.91f, 0.92f, 0.80f, 0.13f)
        fireballMesh = Meshes.sphere(1.0f, 0.52f, 0.14f, 1f)
        fireCoreMesh = Meshes.sphere(1.0f, 0.87f, 0.50f, 1f)
        fireGlowMesh = Meshes.sphere(1.0f, 0.45f, 0.10f, 0.30f)
        flashQuad = Meshes.clipQuad(0.86f, 0.92f, 1.0f)
        freezeQuad = Meshes.clipQuad(0.60f, 0.85f, 1.0f)
        eyeMeshes.clear()
        runeLines = buildRuneLines()
        stars = buildStars()

        Matrix.setIdentityM(identM, 0)
        GLES20.glClearColor(fog[0], fog[1], fog[2], 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        lastNanos = 0L
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewWidth = width
        viewHeight = height
        GLES20.glViewport(0, 0, width, height)
        val aspect = if (height > 0) width.toFloat() / height else 1f
        Matrix.perspectiveM(projM, 0, 68f, aspect, 0.1f, 140f)
        // tan(horizontal half-FOV) = 1 / projM[0]; keeps enemies on-screen.
        game.viewHalfWidthFactor = 1f / projM[0]
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        var dt = if (lastNanos == 0L) 0.016f else (now - lastNanos) / 1_000_000_000f
        lastNanos = now
        dt = dt.coerceIn(0f, 0.05f)

        game.update(dt)
        val events = game.drainEvents()
        if (events.isNotEmpty()) onEvents?.invoke(events)
        onHud?.invoke(game.hudSnapshot())
        val snap = game.worldSnapshot()

        // camera: gentle idle sway + damage shake
        val t = snap.time
        var ex = sin(t * 0.5).toFloat() * 0.15f
        var ey = 1.7f + sin(t * 0.83).toFloat() * 0.05f
        if (snap.shake > 0f) {
            ex += (Random.nextFloat() - 0.5f) * 0.22f * snap.shake
            ey += (Random.nextFloat() - 0.5f) * 0.18f * snap.shake
        }
        Matrix.setLookAtM(viewM, 0, ex, ey, 0.6f, 0f, 1.15f, -12f, 0f, 1f, 0f)

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        // sky: stars + moon
        drawPoints(stars, identM, 1f, 0f)
        model(identM, -16f, 13.5f, -58f, 3.2f, 3.2f, 0.8f)
        drawUnlit(moonMesh, modelM, 1f, 0f)
        model(identM, -16f, 13.5f, -58f, 5.4f, 5.4f, 0.8f)
        blendOn(additive = true)
        drawUnlit(moonGlowMesh, modelM, 1f, 0f)
        blendOff()

        // ground + rune lines
        drawLit(groundMesh, identM, 0.055f, 0.05f, 0.11f, floatArrayOf(1f, 1f, 1f))
        val pulse = 0.72f + 0.28f * sin(t * 2.4).toFloat()
        blendOn(additive = false)
        drawUnlitLines(runeLines, identM, pulse, 1f)
        blendOff()

        // enemies
        for (e in snap.enemies) drawEnemy(e)

        // fireballs
        for (p in snap.projectiles) {
            model(identM, p.x, p.y, p.z, 0.30f, 0.30f, 0.30f)
            drawUnlit(fireballMesh, modelM, 1f, 1f)
            model(identM, p.x, p.y, p.z, 0.17f, 0.17f, 0.17f)
            drawUnlit(fireCoreMesh, modelM, 1f, 1f)
            model(identM, p.x, p.y, p.z, 0.68f, 0.68f, 0.68f)
            blendOn(additive = true)
            GLES20.glDepthMask(false)
            drawUnlit(fireGlowMesh, modelM, 1f, 1f)
            GLES20.glDepthMask(true)
            blendOff()
        }

        // particles
        particles.begin()
        for (pt in snap.particles) {
            particles.add(pt.x, pt.y, pt.z, pt.r, pt.g, pt.b, pt.a, pt.size)
        }
        particles.finish()
        blendOn(additive = false)
        GLES20.glDepthMask(false)
        drawPoints(particles, identM, 1f, 1f)
        GLES20.glDepthMask(true)
        blendOff()

        // lightning
        if (snap.bolts.isNotEmpty()) {
            buildBolts(snap.bolts)
            blendOn(additive = false)
            GLES20.glDepthMask(false)
            drawUnlitLines(boltLinesMesh(), identM, 1f, 0f)
            GLES20.glDepthMask(true)
            blendOff()
        }

        // fullscreen overlays in clip space
        if (snap.freezeLeft > 0f) drawClipQuad(freezeQuad, 0.07f)
        if (snap.screenFlash > 0.02f) drawClipQuad(flashQuad, 0.40f * snap.screenFlash)
    }

    // ------------------------------------------------------------ pieces

    private fun buildStars(): DynPoints {
        val pts = DynPoints(160)
        val rnd = Random(777)
        for (i in 0 until 150) {
            val x = (rnd.nextFloat() * 2f - 1f) * 46f
            val y = 2.5f + rnd.nextFloat() * 28f
            val z = -40f - rnd.nextFloat() * 20f
            val tw = 0.45f + rnd.nextFloat() * 0.55f
            pts.add(x, y, z, 0.9f * tw, 0.93f * tw, 1f * tw, 1f, 0.10f + rnd.nextFloat() * 0.14f)
        }
        pts.finish()
        return pts
    }

    private fun buildRuneLines(): Mesh {
        val pos = ArrayList<Float>()
        val col = ArrayList<Float>()
        fun seg(
            x1: Float, y1: Float, z1: Float, x2: Float, y2: Float, z2: Float,
            r: Float, g: Float, b: Float, a: Float
        ) {
            pos.addAll(listOf(x1, y1, z1, x2, y2, z2))
            col.addAll(listOf(r, g, b, a, r, g, b, a))
        }
        // defence line
        seg(-7.6f, 0.03f, Game.Z_NEAR, 7.6f, 0.03f, Game.Z_NEAR, 0.45f, 0.80f, 1f, 0.85f)
        // lane guides (follow the visible cone: narrow near, wide far)
        seg(-0.8f, 0.03f, Game.Z_NEAR, -14.5f, 0.03f, -58f, 0.45f, 0.80f, 1f, 0.13f)
        seg(0.8f, 0.03f, Game.Z_NEAR, 14.5f, 0.03f, -58f, 0.45f, 0.80f, 1f, 0.13f)
        // rune circle under the player
        val segN = 40
        for (i in 0 until segN) {
            val a0 = (i.toFloat() / segN) * Math.PI * 2.0
            val a1 = ((i + 1).toFloat() / segN) * Math.PI * 2.0
            seg(
                (cos(a0) * 2.1).toFloat(), 0.03f, -0.6f + (sin(a0) * 2.1).toFloat(),
                (cos(a1) * 2.1).toFloat(), 0.03f, -0.6f + (sin(a1) * 2.1).toFloat(),
                0.45f, 0.80f, 1f, 0.5f
            )
        }
        return Meshes.lines(pos.toFloatArray(), col.toFloatArray())
    }

    private fun buildBolts(bolts: List<Game.BoltSnap>) {
        boltLines.begin()
        for (b in bolts) {
            val rnd = Random(b.seed)
            val topX = b.x + (rnd.nextFloat() - 0.5f) * 1.2f
            val topZ = b.z - 1.5f
            val segs = 6
            val pts = ArrayList<FloatArray>()
            pts.add(floatArrayOf(topX, 15f, topZ))
            for (i in 1 until segs) {
                val tt = i.toFloat() / segs
                val jx = (rnd.nextFloat() - 0.5f) * 1.4f * (1f - tt * 0.55f)
                val jz = (rnd.nextFloat() - 0.5f) * 0.8f * (1f - tt * 0.55f)
                pts.add(
                    floatArrayOf(
                        topX + (b.x - topX) * tt + jx,
                        15f + (b.y - 15f) * tt,
                        topZ + (b.z - topZ) * tt + jz
                    )
                )
            }
            pts.add(floatArrayOf(b.x, b.y, b.z))
            // halo passes (offset) + core pass
            for (pass in 0 until 3) {
                val off = when (pass) {
                    0 -> -0.09f
                    1 -> 0.09f
                    else -> 0f
                }
                val isCore = pass == 2
                val r = if (isCore) 0.93f else 0.55f
                val g = if (isCore) 0.97f else 0.78f
                val bl = 1.0f
                val a = (if (isCore) 0.95f else 0.30f) * b.alpha
                for (i in 1 until pts.size) {
                    val p0 = pts[i - 1]
                    val p1 = pts[i]
                    boltLines.vert(p0[0] + off, p0[1], p0[2], r, g, bl, a)
                    boltLines.vert(p1[0] + off, p1[1], p1[2], r, g, bl, a)
                }
            }
        }
        boltLines.finish()
    }

    private fun boltLinesMesh(): Mesh {
        // Wrap the dynamic buffers in a Mesh view (cheap, rebuilt per frame).
        return Mesh(boltLines.pos, null, boltLines.col, null, boltLines.count)
    }

    private fun drawEnemy(s: Game.EnemySnap) {
        val kind = s.kind
        val body = when (kind) {
            Game.Kind.SMALL -> floatArrayOf(0.075f, 0.10f, 0.15f)
            Game.Kind.MEDIUM -> floatArrayOf(0.09f, 0.11f, 0.17f)
            Game.Kind.BRUTE -> floatArrayOf(0.12f, 0.09f, 0.16f)
        }
        val tint = when {
            s.frozen -> floatArrayOf(0.72f, 0.95f, 1.50f)
            s.flash01 > 0f -> floatArrayOf(
                1f + 1.6f * s.flash01, 1f - 0.55f * s.flash01, 1f - 0.55f * s.flash01
            )
            else -> floatArrayOf(1f, 1f, 1f)
        }
        val swing = if (s.frozen) 0f else sin(s.phase) * 0.5f
        val swingDeg = Math.toDegrees(swing.toDouble()).toFloat()
        val bob = if (s.frozen) 0f else abs(sin(s.phase)) * 0.07f

        val base = FloatArray(16)
        Matrix.setIdentityM(base, 0)
        Matrix.translateM(base, 0, s.x, bob, s.z)
        Matrix.scaleM(base, 0, s.scale, s.scale, s.scale)

        val lr = body[0] * 0.7f; val lg = body[1] * 0.7f; val lb = body[2] * 0.7f
        // legs
        part(base, -0.16f, 0.92f, 0f, swingDeg, 0f, 0f, -0.42f, 0f, 0.20f, 0.90f, 0.22f)
        drawLit(boxLit, modelM, lr, lg, lb, tint)
        part(base, 0.16f, 0.92f, 0f, -swingDeg, 0f, 0f, -0.42f, 0f, 0.20f, 0.90f, 0.22f)
        drawLit(boxLit, modelM, lr, lg, lb, tint)
        // torso
        part(base, 0f, 1.32f, 0f, 0f, 0f, 0f, 0f, 0f, 0.66f, 0.85f, 0.38f)
        drawLit(boxLit, modelM, body[0], body[1], body[2], tint)
        // arms (slight forward reach, opposite swing to legs)
        part(base, -0.42f, 1.68f, 0f, -swingDeg - 18f, 0f, 0f, -0.36f, 0f, 0.17f, 0.80f, 0.17f)
        drawLit(boxLit, modelM, lr, lg, lb, tint)
        part(base, 0.42f, 1.68f, 0f, swingDeg - 18f, 0f, 0f, -0.36f, 0f, 0.17f, 0.80f, 0.17f)
        drawLit(boxLit, modelM, lr, lg, lb, tint)
        // head
        part(base, 0f, 2.0f, 0f, 0f, 0f, 0f, 0f, 0f, 0.46f, 0.50f, 0.44f)
        drawLit(boxLit, modelM, body[0] * 1.15f, body[1] * 1.15f, body[2] * 1.15f, tint)
        // horns
        if (kind != Game.Kind.SMALL) {
            part(base, -0.20f, 2.22f, 0f, 0f, -28f, 0f, 0f, 0f, 0.20f, 0.36f, 0.20f)
            drawLit(coneLit, modelM, 0.36f, 0.33f, 0.50f, tint)
            part(base, 0.20f, 2.22f, 0f, 0f, 28f, 0f, 0f, 0f, 0.20f, 0.36f, 0.20f)
            drawLit(coneLit, modelM, 0.36f, 0.33f, 0.50f, tint)
        }
        // glowing eyes (unlit)
        val eyeColor = when (kind) {
            Game.Kind.SMALL -> floatArrayOf(1.0f, 0.90f, 0.35f)
            Game.Kind.MEDIUM -> floatArrayOf(1.0f, 0.67f, 0.16f)
            Game.Kind.BRUTE -> floatArrayOf(1.0f, 0.27f, 0.24f)
        }
        val eyeMesh = eyeMeshes.getOrPut(kind.ordinal) {
            Meshes.boxUnlit(eyeColor[0], eyeColor[1], eyeColor[2], 1f)
        }
        part(base, -0.11f, 2.03f, 0.235f, 0f, 0f, 0f, 0f, 0f, 0.075f, 0.055f, 0.03f)
        drawUnlit(eyeMesh, modelM, 1f, 1f)
        part(base, 0.11f, 2.03f, 0.235f, 0f, 0f, 0f, 0f, 0f, 0.075f, 0.055f, 0.03f)
        drawUnlit(eyeMesh, modelM, 1f, 1f)
    }

    /** model = base * T(pivot) * Rx * Rz * T(geom) * S(size), written into modelM. */
    private fun part(
        base: FloatArray,
        px: Float, py: Float, pz: Float,
        rxDeg: Float, rzDeg: Float,
        gx: Float, gy: Float, gz: Float,
        sx: Float, sy: Float, sz: Float
    ) {
        Matrix.setIdentityM(tmpM, 0)
        Matrix.translateM(tmpM, 0, px, py, pz)
        if (rxDeg != 0f) Matrix.rotateM(tmpM, 0, rxDeg, 1f, 0f, 0f)
        if (rzDeg != 0f) Matrix.rotateM(tmpM, 0, rzDeg, 0f, 0f, 1f)
        Matrix.translateM(tmpM, 0, gx, gy, gz)
        Matrix.scaleM(tmpM, 0, sx, sy, sz)
        Matrix.multiplyMM(modelM, 0, base, 0, tmpM, 0)
    }

    private fun model(
        base: FloatArray, tx: Float, ty: Float, tz: Float,
        sx: Float, sy: Float, sz: Float
    ) {
        Matrix.setIdentityM(tmpM, 0)
        Matrix.translateM(tmpM, 0, tx, ty, tz)
        Matrix.scaleM(tmpM, 0, sx, sy, sz)
        Matrix.multiplyMM(modelM, 0, base, 0, tmpM, 0)
    }

    // ------------------------------------------------------------ draw helpers
    // Invariant: every helper leaves all vertex attrib arrays disabled.

    private fun drawLit(
        mesh: Mesh, model: FloatArray,
        r: Float, g: Float, b: Float, tint: FloatArray
    ) {
        lit.use()
        Matrix.multiplyMM(mvM, 0, viewM, 0, model, 0)
        Matrix.multiplyMM(mvpM, 0, projM, 0, mvM, 0)
        GLES20.glUniformMatrix4fv(litMVP, 1, false, mvpM, 0)
        GLES20.glUniformMatrix4fv(litMV, 1, false, mvM, 0)
        GLES20.glUniform3f(litColor, r, g, b)
        GLES20.glUniform3f(litTint, tint[0], tint[1], tint[2])
        GLES20.glUniform3f(litFog, fog[0], fog[1], fog[2])
        GLES20.glEnableVertexAttribArray(litPos)
        GLES20.glVertexAttribPointer(litPos, 3, GLES20.GL_FLOAT, false, 0, mesh.positions)
        if (mesh.normals != null && litNor >= 0) {
            GLES20.glEnableVertexAttribArray(litNor)
            GLES20.glVertexAttribPointer(litNor, 3, GLES20.GL_FLOAT, false, 0, mesh.normals)
        }
        if (mesh.indices != null) {
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, mesh.count, GLES20.GL_UNSIGNED_SHORT, mesh.indices)
        } else {
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, mesh.count)
        }
        GLES20.glDisableVertexAttribArray(litPos)
        if (mesh.normals != null && litNor >= 0) GLES20.glDisableVertexAttribArray(litNor)
    }

    private fun drawUnlit(mesh: Mesh, model: FloatArray, alpha: Float, useFog: Float) {
        unlit.use()
        Matrix.multiplyMM(mvM, 0, viewM, 0, model, 0)
        Matrix.multiplyMM(mvpM, 0, projM, 0, mvM, 0)
        GLES20.glUniformMatrix4fv(unMVP, 1, false, mvpM, 0)
        GLES20.glUniformMatrix4fv(unMV, 1, false, mvM, 0)
        GLES20.glUniform1f(unAlpha, alpha)
        GLES20.glUniform1f(unUseFog, useFog)
        GLES20.glUniform3f(unFogColor, fog[0], fog[1], fog[2])
        GLES20.glUniform1f(unPointScale, 1f)
        GLES20.glEnableVertexAttribArray(unPos)
        GLES20.glVertexAttribPointer(unPos, 3, GLES20.GL_FLOAT, false, 0, mesh.positions)
        if (mesh.colors != null && unCol >= 0) {
            GLES20.glEnableVertexAttribArray(unCol)
            GLES20.glVertexAttribPointer(unCol, 4, GLES20.GL_FLOAT, false, 0, mesh.colors)
        }
        if (mesh.indices != null) {
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, mesh.count, GLES20.GL_UNSIGNED_SHORT, mesh.indices)
        } else {
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, mesh.count)
        }
        GLES20.glDisableVertexAttribArray(unPos)
        if (mesh.colors != null && unCol >= 0) GLES20.glDisableVertexAttribArray(unCol)
    }

    private fun drawUnlitLines(mesh: Mesh, model: FloatArray, alpha: Float, useFog: Float) {
        unlit.use()
        Matrix.multiplyMM(mvM, 0, viewM, 0, model, 0)
        Matrix.multiplyMM(mvpM, 0, projM, 0, mvM, 0)
        GLES20.glUniformMatrix4fv(unMVP, 1, false, mvpM, 0)
        GLES20.glUniformMatrix4fv(unMV, 1, false, mvM, 0)
        GLES20.glUniform1f(unAlpha, alpha)
        GLES20.glUniform1f(unUseFog, useFog)
        GLES20.glUniform3f(unFogColor, fog[0], fog[1], fog[2])
        GLES20.glUniform1f(unPointScale, 1f)
        GLES20.glEnableVertexAttribArray(unPos)
        GLES20.glVertexAttribPointer(unPos, 3, GLES20.GL_FLOAT, false, 0, mesh.positions)
        if (mesh.colors != null && unCol >= 0) {
            GLES20.glEnableVertexAttribArray(unCol)
            GLES20.glVertexAttribPointer(unCol, 4, GLES20.GL_FLOAT, false, 0, mesh.colors)
        }
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, mesh.count)
        GLES20.glDisableVertexAttribArray(unPos)
        if (mesh.colors != null && unCol >= 0) GLES20.glDisableVertexAttribArray(unCol)
    }

    private fun drawPoints(points: DynPoints, model: FloatArray, alpha: Float, useFog: Float) {
        if (points.count == 0) return
        unlit.use()
        Matrix.multiplyMM(mvM, 0, viewM, 0, model, 0)
        Matrix.multiplyMM(mvpM, 0, projM, 0, mvM, 0)
        GLES20.glUniformMatrix4fv(unMVP, 1, false, mvpM, 0)
        GLES20.glUniformMatrix4fv(unMV, 1, false, mvM, 0)
        GLES20.glUniform1f(unAlpha, alpha)
        GLES20.glUniform1f(unUseFog, useFog)
        GLES20.glUniform3f(unFogColor, fog[0], fog[1], fog[2])
        GLES20.glUniform1f(unPointScale, viewHeight * 0.5f * projM[5])
        GLES20.glEnableVertexAttribArray(unPos)
        GLES20.glVertexAttribPointer(unPos, 3, GLES20.GL_FLOAT, false, 0, points.pos)
        if (unCol >= 0) {
            GLES20.glEnableVertexAttribArray(unCol)
            GLES20.glVertexAttribPointer(unCol, 4, GLES20.GL_FLOAT, false, 0, points.col)
        }
        if (unSize >= 0) {
            GLES20.glEnableVertexAttribArray(unSize)
            GLES20.glVertexAttribPointer(unSize, 1, GLES20.GL_FLOAT, false, 0, points.size)
        }
        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, points.count)
        GLES20.glDisableVertexAttribArray(unPos)
        if (unCol >= 0) GLES20.glDisableVertexAttribArray(unCol)
        if (unSize >= 0) GLES20.glDisableVertexAttribArray(unSize)
    }

    private fun drawClipQuad(mesh: Mesh, alpha: Float) {
        unlit.use()
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glUniformMatrix4fv(unMVP, 1, false, identM, 0)
        GLES20.glUniformMatrix4fv(unMV, 1, false, identM, 0)
        GLES20.glUniform1f(unAlpha, alpha)
        GLES20.glUniform1f(unUseFog, 0f)
        GLES20.glUniform3f(unFogColor, fog[0], fog[1], fog[2])
        GLES20.glUniform1f(unPointScale, 1f)
        blendOn(additive = false)
        GLES20.glEnableVertexAttribArray(unPos)
        GLES20.glVertexAttribPointer(unPos, 3, GLES20.GL_FLOAT, false, 0, mesh.positions)
        if (mesh.colors != null && unCol >= 0) {
            GLES20.glEnableVertexAttribArray(unCol)
            GLES20.glVertexAttribPointer(unCol, 4, GLES20.GL_FLOAT, false, 0, mesh.colors)
        }
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, mesh.count, GLES20.GL_UNSIGNED_SHORT, mesh.indices)
        GLES20.glDisableVertexAttribArray(unPos)
        if (mesh.colors != null && unCol >= 0) GLES20.glDisableVertexAttribArray(unCol)
        blendOff()
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    private fun blendOn(additive: Boolean) {
        GLES20.glEnable(GLES20.GL_BLEND)
        if (additive) {
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE)
        } else {
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        }
    }

    private fun blendOff() {
        GLES20.glDisable(GLES20.GL_BLEND)
    }
}
