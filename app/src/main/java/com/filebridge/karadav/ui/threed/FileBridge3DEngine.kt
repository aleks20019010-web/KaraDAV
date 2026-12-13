package com.filebridge.karadav.ui.threed

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.GLES20
import android.opengl.Matrix
import android.view.TextureView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import java.util.concurrent.locks.ReentrantLock
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLContext
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.egl.EGLSurface
import javax.microedition.khronos.opengles.GL10
import kotlin.concurrent.withLock
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class Scene3DMode {
    DISCONNECTED,
    CONNECTED,
    UPLOADING,
    DOWNLOADING,
    PAUSED
}

object FileBridge3DController {
    @Volatile var mode: Scene3DMode = Scene3DMode.DISCONNECTED
    @Volatile var speedNormalized: Float = 0f
    @Volatile var progress: Float = 0f
    @Volatile var activeCount: Int = 0
    @Volatile var isHomeViewport: Boolean = true

    @Volatile var targetYawDeg: Float = 0f
    @Volatile var targetPitchDeg: Float = 0f
    @Volatile var pulseIntensity: Float = 0f
    @Volatile var parallaxX: Float = 0f
    @Volatile var parallaxY: Float = 0f
    @Volatile var dropBurstNode: Int = 0 // 1 = Phone, 2 = PC
    @Volatile var dropBurstIntensity: Float = 0f

    fun addOrbitDrag(deltaX: Float, deltaY: Float) {
        targetYawDeg = (targetYawDeg + deltaX * 0.28f).coerceIn(-65f, 65f)
        targetPitchDeg = (targetPitchDeg + deltaY * 0.18f).coerceIn(-22f, 28f)
    }

    fun triggerPulse() {
        pulseIntensity = 1f
    }

    fun triggerDropBurst(targetIsPc: Boolean) {
        dropBurstNode = if (targetIsPc) 2 else 1
        dropBurstIntensity = 1f
        pulseIntensity = 1f
    }

    fun resetOrbit() {
        targetYawDeg = 0f
        targetPitchDeg = 0f
        pulseIntensity = 0.7f
    }
}

class FileBridge3DView(context: Context) : TextureView(context), TextureView.SurfaceTextureListener {
    private val renderer = FileBridge3DRenderer()
    private var renderThread: GLRenderThread? = null
    private var isPaused = false

    init {
        isOpaque = true
        surfaceTextureListener = this
    }

    fun onResume() {
        isPaused = false
        renderThread?.setPaused(false)
    }

    fun onPause() {
        isPaused = true
        renderThread?.setPaused(true)
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        renderThread?.requestExitAndWait()
        renderThread = GLRenderThread(surface, width, height, renderer).apply {
            setPaused(isPaused)
            start()
        }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        renderThread?.onWindowResize(width, height)
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        renderThread?.requestExitAndWait()
        renderThread = null
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    private class GLRenderThread(
        private val surfaceTexture: SurfaceTexture,
        initialWidth: Int,
        initialHeight: Int,
        private val renderer: FileBridge3DRenderer
    ) : Thread("FileBridge3D-GL") {

        private val lock = ReentrantLock()
        private val condition = lock.newCondition()
        private var shouldExit = false
        private var paused = false
        private var sizeChanged = true
        private var width = initialWidth
        private var height = initialHeight

        fun setPaused(value: Boolean) {
            lock.withLock {
                paused = value
                condition.signalAll()
            }
        }

        fun onWindowResize(w: Int, h: Int) {
            lock.withLock {
                width = w
                height = h
                sizeChanged = true
                condition.signalAll()
            }
        }

        fun requestExitAndWait() {
            lock.withLock {
                shouldExit = true
                condition.signalAll()
            }
            try {
                join(1500)
            } catch (_: InterruptedException) {
                currentThread().interrupt()
            }
        }

        override fun run() {
            val egl = EGLContext.getEGL() as EGL10
            var eglDisplay: EGLDisplay = EGL10.EGL_NO_DISPLAY
            var eglContext: EGLContext = EGL10.EGL_NO_CONTEXT
            var eglSurface: EGLSurface = EGL10.EGL_NO_SURFACE

            try {
                eglDisplay = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY)
                if (eglDisplay === EGL10.EGL_NO_DISPLAY) return
                val version = IntArray(2)
                if (!egl.eglInitialize(eglDisplay, version)) return

                val configSpec = intArrayOf(
                    EGL10.EGL_RENDERABLE_TYPE, 4,
                    EGL10.EGL_RED_SIZE, 8,
                    EGL10.EGL_GREEN_SIZE, 8,
                    EGL10.EGL_BLUE_SIZE, 8,
                    EGL10.EGL_ALPHA_SIZE, 8,
                    EGL10.EGL_DEPTH_SIZE, 16,
                    EGL10.EGL_STENCIL_SIZE, 0,
                    EGL10.EGL_NONE
                )
                val configs = arrayOfNulls<EGLConfig>(1)
                val numConfigs = IntArray(1)
                if (!egl.eglChooseConfig(eglDisplay, configSpec, configs, 1, numConfigs) || numConfigs[0] <= 0) {
                    return
                }
                val eglConfig = configs[0] ?: return
                val attribList = intArrayOf(0x3098, 2, EGL10.EGL_NONE)
                eglContext = egl.eglCreateContext(eglDisplay, eglConfig, EGL10.EGL_NO_CONTEXT, attribList)
                if (eglContext === EGL10.EGL_NO_CONTEXT) return

                eglSurface = egl.eglCreateWindowSurface(eglDisplay, eglConfig, surfaceTexture, null)
                if (eglSurface === EGL10.EGL_NO_SURFACE) return
                if (!egl.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return

                renderer.onSurfaceCreated(null, eglConfig)

                while (true) {
                    var w: Int
                    var h: Int
                    var doResize: Boolean
                    lock.withLock {
                        while (paused && !shouldExit) {
                            try {
                                condition.await()
                            } catch (_: InterruptedException) {
                                shouldExit = true
                            }
                        }
                        if (shouldExit) return
                        w = width
                        h = height
                        doResize = sizeChanged
                        sizeChanged = false
                    }

                    if (doResize && w > 0 && h > 0) {
                        renderer.onSurfaceChanged(null, w, h)
                    }
                    renderer.onDrawFrame(null)
                    egl.eglSwapBuffers(eglDisplay, eglSurface)
                    try {
                        sleep(16)
                    } catch (_: InterruptedException) {
                        return
                    }
                }
            } finally {
                if (eglDisplay !== EGL10.EGL_NO_DISPLAY) {
                    egl.eglMakeCurrent(eglDisplay, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_CONTEXT)
                    if (eglSurface !== EGL10.EGL_NO_SURFACE) {
                        egl.eglDestroySurface(eglDisplay, eglSurface)
                    }
                    if (eglContext !== EGL10.EGL_NO_CONTEXT) {
                        egl.eglDestroyContext(eglDisplay, eglContext)
                    }
                    egl.eglTerminate(eglDisplay)
                }
            }
        }
    }
}

private class Mesh3D(
    vertices: FloatArray,
    indices: ShortArray
) {
    val vertexBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(vertices.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(vertices)
            position(0)
        }

    val indexBuffer: ShortBuffer = ByteBuffer
        .allocateDirect(indices.size * 2)
        .order(ByteOrder.nativeOrder())
        .asShortBuffer()
        .apply {
            put(indices)
            position(0)
        }

    val indexCount: Int = indices.size
}

private class FileBridge3DRenderer : GLSurfaceView.Renderer {

    private var meshProgram = 0
    private var lineProgram = 0

    // Mesh shader locations
    private var mAttrPos = 0
    private var mAttrNorm = 0
    private var mUniMvp = 0
    private var mUniModel = 0
    private var mUniColor = 0
    private var mUniEmissive = 0
    private var mUniCameraPos = 0
    private var mUniLightPos = 0
    private var mUniFogColor = 0

    // Line shader locations
    private var lAttrPos = 0
    private var lUniMvp = 0
    private var lUniColor = 0
    private var lUniAlpha = 0
    private var lUniFadeRadius = 0

    // Meshes
    private lateinit var phoneBodyMesh: Mesh3D
    private lateinit var phoneScreenMesh: Mesh3D
    private lateinit var phoneCameraMesh: Mesh3D
    private lateinit var serverTowerMesh: Mesh3D
    private lateinit var serverCoreMesh: Mesh3D
    private lateinit var serverMonitorMesh: Mesh3D
    private lateinit var serverBaseMesh: Mesh3D
    private lateinit var haloRingMesh: Mesh3D
    private lateinit var smallRingMesh: Mesh3D
    private lateinit var signalRingMesh: Mesh3D
    private lateinit var packetMesh: Mesh3D
    private lateinit var dustMesh: Mesh3D

    // Lines
    private lateinit var floorGridBuffer: FloatBuffer
    private var floorGridVertexCount = 0
    private lateinit var bridgeArcBuffer: FloatBuffer
    private lateinit var bridgeFilamentBuffer: FloatBuffer
    private val bridgeArcSteps = 44

    // Pre-allocated matrices (zero per-frame GC)
    private val projMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val modelMatrix = FloatArray(16)
    private val tempMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)

    // Smooth interpolated camera & animation state
    private var lastFrameNanos = System.nanoTime()
    private var simTime = 0f
    private var packetPhase = 0f
    private var ripplePhase = 0f
    private var curYaw = 0f
    private var curPitch = 0f
    private var curParallaxX = 0f
    private var curParallaxY = 0f
    private var curCamY = 1.05f
    private var curCamZ = 5.45f
    private var curLookY = -0.35f
    private var curBridgeGlow = 0.25f

    // Star/dust particle coordinates
    private val dustCount = 24
    private val dustCoords = FloatArray(dustCount * 3)
    private val dustSpeeds = FloatArray(dustCount)

    init {
        for (i in 0 until dustCount) {
            val angle = i * 2.39996f
            val radius = 2.4f + (i % 7) * 0.65f
            dustCoords[i * 3] = cos(angle) * radius
            dustCoords[i * 3 + 1] = -1.2f + (i % 9) * 0.42f
            dustCoords[i * 3 + 2] = sin(angle) * radius - 1.0f
            dustSpeeds[i] = 0.25f + (i % 5) * 0.12f
        }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.016f, 0.024f, 0.055f, 1.0f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        meshProgram = createProgram(MESH_VERTEX_SHADER, MESH_FRAGMENT_SHADER)
        mAttrPos = GLES20.glGetAttribLocation(meshProgram, "aPosition")
        mAttrNorm = GLES20.glGetAttribLocation(meshProgram, "aNormal")
        mUniMvp = GLES20.glGetUniformLocation(meshProgram, "uMvpMatrix")
        mUniModel = GLES20.glGetUniformLocation(meshProgram, "uModelMatrix")
        mUniColor = GLES20.glGetUniformLocation(meshProgram, "uBaseColor")
        mUniEmissive = GLES20.glGetUniformLocation(meshProgram, "uEmissive")
        mUniCameraPos = GLES20.glGetUniformLocation(meshProgram, "uCameraPos")
        mUniLightPos = GLES20.glGetUniformLocation(meshProgram, "uLightPos")
        mUniFogColor = GLES20.glGetUniformLocation(meshProgram, "uFogColor")

        lineProgram = createProgram(LINE_VERTEX_SHADER, LINE_FRAGMENT_SHADER)
        lAttrPos = GLES20.glGetAttribLocation(lineProgram, "aPosition")
        lUniMvp = GLES20.glGetUniformLocation(lineProgram, "uMvpMatrix")
        lUniColor = GLES20.glGetUniformLocation(lineProgram, "uColor")
        lUniAlpha = GLES20.glGetUniformLocation(lineProgram, "uAlpha")
        lUniFadeRadius = GLES20.glGetUniformLocation(lineProgram, "uFadeRadius")

        // Construct crisp 3D meshes with exact analytical normals
        phoneBodyMesh = createBoxMesh(0.58f, 1.12f, 0.10f)
        phoneScreenMesh = createBoxMesh(0.50f, 0.98f, 0.02f)
        phoneCameraMesh = createBoxMesh(0.20f, 0.14f, 0.04f)

        serverTowerMesh = createBoxMesh(0.68f, 1.24f, 0.68f)
        serverCoreMesh = createBoxMesh(0.54f, 0.96f, 0.71f)
        serverMonitorMesh = createBoxMesh(0.84f, 0.50f, 0.05f)
        serverBaseMesh = createBoxMesh(0.96f, 0.10f, 0.96f)

        haloRingMesh = createTorusMesh(0.95f, 0.024f, 36, 10)
        smallRingMesh = createTorusMesh(0.76f, 0.020f, 32, 10)
        signalRingMesh = createTorusMesh(0.58f, 0.015f, 36, 8)
        packetMesh = createOctahedronMesh(0.115f)
        dustMesh = createOctahedronMesh(0.032f)

        buildFloorGrid()
        bridgeArcBuffer = ByteBuffer
            .allocateDirect((bridgeArcSteps + 1) * 3 * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        bridgeFilamentBuffer = ByteBuffer
            .allocateDirect((bridgeArcSteps + 1) * 3 * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()

        lastFrameNanos = System.nanoTime()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        val aspect = width.toFloat() / height.coerceAtLeast(1).toFloat()
        Matrix.perspectiveM(projMatrix, 0, 46f, aspect, 0.1f, 45f)
    }

    override fun onDrawFrame(gl: GL10?) {
        val nowNanos = System.nanoTime()
        val dt = ((nowNanos - lastFrameNanos) / 1_000_000_000.0).toFloat().coerceIn(0.001f, 0.05f)
        lastFrameNanos = nowNanos
        simTime += dt

        val mode = FileBridge3DController.mode
        val speedNorm = FileBridge3DController.speedNormalized.coerceIn(0f, 1f)
        val isHome = FileBridge3DController.isHomeViewport

        // Gentle spring-damped orbit, device tilt parallax & pulse decay
        val lerpRate = (dt * 6.5f).coerceAtMost(1f)
        curYaw += (FileBridge3DController.targetYawDeg - curYaw) * lerpRate
        curPitch += (FileBridge3DController.targetPitchDeg - curPitch) * lerpRate
        val parallaxRate = (dt * 8.5f).coerceAtMost(1f)
        curParallaxX += (FileBridge3DController.parallaxX - curParallaxX) * parallaxRate
        curParallaxY += (FileBridge3DController.parallaxY - curParallaxY) * parallaxRate

        val pulse = FileBridge3DController.pulseIntensity
        if (pulse > 0f) {
            FileBridge3DController.pulseIntensity = (pulse - dt * 1.4f).coerceAtLeast(0f)
        }
        val dropBurst = FileBridge3DController.dropBurstIntensity
        if (dropBurst > 0f) {
            FileBridge3DController.dropBurstIntensity = (dropBurst - dt * 1.15f).coerceAtLeast(0f)
        }

        // Camera target framing: centered neatly inside the 3D stage card on Home
        val goalCamY = if (isHome) 0.92f else 1.55f
        val goalCamZ = if (isHome) 4.65f else 6.10f
        val goalLookY = if (isHome) 0.06f else -0.05f
        curCamY += (goalCamY - curCamY) * (dt * 4.0f).coerceAtMost(1f)
        curCamZ += (goalCamZ - curCamZ) * (dt * 4.0f).coerceAtMost(1f)
        curLookY += (goalLookY - curLookY) * (dt * 4.0f).coerceAtMost(1f)

        val targetGlow = when (mode) {
            Scene3DMode.DISCONNECTED -> 0.18f
            Scene3DMode.CONNECTED -> 0.55f
            Scene3DMode.UPLOADING, Scene3DMode.DOWNLOADING -> 0.95f + pulse * 0.4f
            Scene3DMode.PAUSED -> 0.45f
        }
        curBridgeGlow += (targetGlow - curBridgeGlow) * (dt * 5f).coerceAtMost(1f)

        // Advance packet stream velocity & expanding signal ripples
        val streamSpeed = when (mode) {
            Scene3DMode.UPLOADING, Scene3DMode.DOWNLOADING -> 0.65f + speedNorm * 1.35f
            Scene3DMode.CONNECTED -> 0.22f
            Scene3DMode.PAUSED -> 0f
            Scene3DMode.DISCONNECTED -> 0.08f
        }
        packetPhase = (packetPhase + dt * streamSpeed) % 1.0f
        val rippleSpeed = when (mode) {
            Scene3DMode.UPLOADING, Scene3DMode.DOWNLOADING -> 0.72f + speedNorm * 0.65f
            Scene3DMode.CONNECTED -> 0.36f
            Scene3DMode.PAUSED -> 0.14f
            Scene3DMode.DISCONNECTED -> 0f
        }
        ripplePhase = (ripplePhase + dt * rippleSpeed) % 1.0f

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        // Compute orbiting 3D camera combined with smooth phone-tilt parallax
        val autoOrbitRad = (sin(simTime * 0.28f) * 8f + curYaw + curParallaxX * 14f) * (PI.toFloat() / 180f)
        val pitchRad = (curPitch + curParallaxY * 8.5f) * (PI.toFloat() / 180f)
        val camDist = curCamZ
        val eyeX = sin(autoOrbitRad) * cos(pitchRad) * camDist + curParallaxX * 0.22f
        val eyeY = curCamY + sin(pitchRad) * 1.8f + curParallaxY * 0.14f
        val eyeZ = cos(autoOrbitRad) * cos(pitchRad) * camDist

        Matrix.setLookAtM(
            viewMatrix, 0,
            eyeX, eyeY, eyeZ,
            curParallaxX * 0.16f, curLookY + curParallaxY * 0.08f, 0f,
            0f, 1f, 0f
        )

        // Dynamic light position drifting gently along the bridge
        val lightX = sin(simTime * 0.9f) * 1.8f
        val lightY = 2.4f + sin(simTime * 0.6f) * 0.4f
        val lightZ = 2.8f

        // 1. Draw 3D Perspective Cyber-Grid Floor
        drawFloorGrid(mode)

        // 2. Draw 3D Bridge Arc
        drawBridgeArc(mode, curBridgeGlow)

        // 3. Draw 3D Lit Meshes
        GLES20.glUseProgram(meshProgram)
        GLES20.glUniform3f(mUniCameraPos, eyeX, eyeY, eyeZ)
        GLES20.glUniform3f(mUniLightPos, lightX, lightY, lightZ)
        GLES20.glUniform3f(mUniFogColor, 0.016f, 0.024f, 0.055f)

        val phonePosX = -1.48f
        val phonePosY = 0.08f + sin(simTime * 1.3f) * 0.09f
        val phonePosZ = 0.20f

        val pcPosX = 1.48f
        val pcPosY = 0.14f + cos(simTime * 1.1f) * 0.07f
        val pcPosZ = -0.15f

        val accentR: Float
        val accentG: Float
        val accentB: Float
        when (mode) {
            Scene3DMode.DISCONNECTED -> {
                accentR = 0.95f; accentG = 0.28f; accentB = 0.34f
            }
            Scene3DMode.PAUSED -> {
                accentR = 1.00f; accentG = 0.78f; accentB = 0.16f
            }
            Scene3DMode.UPLOADING -> {
                accentR = 0.00f; accentG = 0.92f; accentB = 0.52f
            }
            else -> {
                accentR = 0.00f; accentG = 0.90f; accentB = 1.00f
            }
        }

        // --- Render 3D Smartphone Node (Left) ---
        val phoneRotY = 24f + sin(simTime * 0.7f) * 8f
        val phoneRotX = -10f + cos(simTime * 0.5f) * 4f
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, phonePosX, phonePosY, phonePosZ)
        Matrix.rotateM(modelMatrix, 0, phoneRotY, 0f, 1f, 0f)
        Matrix.rotateM(modelMatrix, 0, phoneRotX, 1f, 0f, 0f)
        drawMesh(phoneBodyMesh, 0.11f, 0.15f, 0.24f, 0.02f, 0.04f, 0.08f)

        // Glowing Smartphone Screen
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, phonePosX, phonePosY, phonePosZ)
        Matrix.rotateM(modelMatrix, 0, phoneRotY, 0f, 1f, 0f)
        Matrix.rotateM(modelMatrix, 0, phoneRotX, 1f, 0f, 0f)
        Matrix.translateM(modelMatrix, 0, 0f, 0f, 0.056f)
        drawMesh(
            phoneScreenMesh,
            0.05f, 0.22f, 0.32f,
            accentR * 0.45f, accentG * 0.52f, accentB * 0.65f
        )

        // Camera visor on back/top edge
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, phonePosX, phonePosY, phonePosZ)
        Matrix.rotateM(modelMatrix, 0, phoneRotY, 0f, 1f, 0f)
        Matrix.rotateM(modelMatrix, 0, phoneRotX, 1f, 0f, 0f)
        Matrix.translateM(modelMatrix, 0, -0.10f, 0.36f, -0.055f)
        drawMesh(phoneCameraMesh, 0.05f, 0.07f, 0.12f, 0f, 0.15f, 0.22f)

        // Phone orbital halo ring
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, phonePosX, phonePosY, phonePosZ)
        Matrix.rotateM(modelMatrix, 0, 68f, 1f, 0f, 0f)
        Matrix.rotateM(modelMatrix, 0, -18f, 0f, 1f, 0f)
        Matrix.rotateM(modelMatrix, 0, simTime * (38f + speedNorm * 90f), 0f, 0f, 1f)
        drawMesh(smallRingMesh, accentR, accentG, accentB, accentR * 0.6f, accentG * 0.6f, accentB * 0.6f)

        // --- Render 3D PC / KaraDAV Server Node (Right) ---
        val pcRotY = -26f + cos(simTime * 0.65f) * 7f
        // Base plinth
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, pcPosX, pcPosY - 0.68f, pcPosZ)
        Matrix.rotateM(modelMatrix, 0, pcRotY, 0f, 1f, 0f)
        drawMesh(serverBaseMesh, 0.09f, 0.13f, 0.22f, accentR * 0.14f, accentG * 0.18f, accentB * 0.24f)

        // Server Tower Chassis
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, pcPosX, pcPosY, pcPosZ)
        Matrix.rotateM(modelMatrix, 0, pcRotY, 0f, 1f, 0f)
        drawMesh(serverTowerMesh, 0.10f, 0.14f, 0.24f, 0.02f, 0.04f, 0.08f)

        // Glowing Server Core Strip
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, pcPosX, pcPosY, pcPosZ)
        Matrix.rotateM(modelMatrix, 0, pcRotY, 0f, 1f, 0f)
        drawMesh(
            serverCoreMesh,
            0.05f, 0.24f, 0.30f,
            accentR * (0.48f + pulse * 0.3f),
            accentG * (0.55f + pulse * 0.3f),
            accentB * (0.60f + pulse * 0.3f)
        )

        // Floating Holographic PC Monitor above Server
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, pcPosX, pcPosY + 0.94f + sin(simTime * 1.7f) * 0.04f, pcPosZ + 0.06f)
        Matrix.rotateM(modelMatrix, 0, pcRotY, 0f, 1f, 0f)
        Matrix.rotateM(modelMatrix, 0, 8f, 1f, 0f, 0f)
        drawMesh(
            serverMonitorMesh,
            0.06f, 0.20f, 0.32f,
            0.00f, 0.45f, 0.58f
        )

        // Server orbital halo ring
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, pcPosX, pcPosY - 0.15f, pcPosZ)
        Matrix.rotateM(modelMatrix, 0, 74f, 1f, 0f, 0f)
        Matrix.rotateM(modelMatrix, 0, 15f, 0f, 1f, 0f)
        Matrix.rotateM(modelMatrix, 0, -simTime * (34f + speedNorm * 85f), 0f, 0f, 1f)
        drawMesh(haloRingMesh, accentR, accentG, accentB, accentR * 0.55f, accentG * 0.55f, accentB * 0.55f)

        // --- Expanding Signal Rings around Nodes ---
        if (mode != Scene3DMode.DISCONNECTED) {
            for (rIdx in 0..1) {
                val p = (ripplePhase + rIdx * 0.5f) % 1.0f
                val ringScale = 0.72f + p * 1.45f
                val fade = (1.0f - p) * (if (mode == Scene3DMode.PAUSED) 0.35f else 0.78f)
                // Phone node ripple
                Matrix.setIdentityM(modelMatrix, 0)
                Matrix.translateM(modelMatrix, 0, phonePosX, phonePosY - 0.52f + p * 0.42f, phonePosZ)
                Matrix.rotateM(modelMatrix, 0, 90f, 1f, 0f, 0f)
                Matrix.scaleM(modelMatrix, 0, ringScale, ringScale, 1f)
                drawMesh(
                    signalRingMesh,
                    accentR * fade, accentG * fade, accentB * fade,
                    accentR * fade * 0.85f, accentG * fade * 0.85f, accentB * fade * 0.85f
                )

                // PC server node ripple
                Matrix.setIdentityM(modelMatrix, 0)
                Matrix.translateM(modelMatrix, 0, pcPosX, pcPosY - 0.58f + p * 0.48f, pcPosZ)
                Matrix.rotateM(modelMatrix, 0, 90f, 1f, 0f, 0f)
                Matrix.scaleM(modelMatrix, 0, ringScale * 1.12f, ringScale * 1.12f, 1f)
                drawMesh(
                    signalRingMesh,
                    accentR * fade, accentG * fade, accentB * fade,
                    accentR * fade * 0.85f, accentG * fade * 0.85f, accentB * fade * 0.85f
                )
            }
        }

        // --- Drop Burst Shockwave & Radial Sparks when dropping a file/folder ---
        if (dropBurst > 0.01f && FileBridge3DController.dropBurstNode != 0) {
            val isPcTarget = FileBridge3DController.dropBurstNode == 2
            val bx = if (isPcTarget) pcPosX else phonePosX
            val by = if (isPcTarget) pcPosY else phonePosY
            val bz = if (isPcTarget) pcPosZ else phonePosZ
            val burstProgress = 1.0f - dropBurst
            val waveScale = 0.9f + burstProgress * 2.1f
            val burstR = if (isPcTarget) 0.00f else 0.00f
            val burstG = if (isPcTarget) 0.96f else 0.90f
            val burstB = if (isPcTarget) 0.58f else 1.00f

            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, bx, by, bz)
            Matrix.rotateM(modelMatrix, 0, 78f, 1f, 0f, 0f)
            Matrix.scaleM(modelMatrix, 0, waveScale, waveScale, 1.3f)
            drawMesh(
                signalRingMesh,
                burstR * dropBurst, burstG * dropBurst, burstB * dropBurst,
                burstR * dropBurst * 1.2f, burstG * dropBurst * 1.2f, burstB * dropBurst * 1.2f
            )

            // 6 radial burst sparks
            for (s in 0 until 6) {
                val ang = s * (PI.toFloat() * 2f / 6f) + simTime * 2f
                val rad = 0.35f + burstProgress * 1.05f
                val sx = bx + cos(ang) * rad
                val sy = by + sin(burstProgress * PI.toFloat()) * 0.45f + sin(ang) * 0.22f
                val sz = bz + sin(ang) * rad
                val sc = (0.85f * dropBurst).coerceAtLeast(0.05f)
                Matrix.setIdentityM(modelMatrix, 0)
                Matrix.translateM(modelMatrix, 0, sx, sy, sz)
                Matrix.rotateM(modelMatrix, 0, simTime * 220f + s * 40f, 1f, 1f, 0f)
                Matrix.scaleM(modelMatrix, 0, sc, sc, sc)
                drawMesh(
                    packetMesh,
                    burstR, burstG, burstB,
                    burstR * dropBurst, burstG * dropBurst, burstB * dropBurst
                )
            }
        }

        // --- Render 3D Flying Data Packets + Glowing Comet Trails along the Bridge ---
        val packetCount = when (mode) {
            Scene3DMode.UPLOADING, Scene3DMode.DOWNLOADING -> 5
            Scene3DMode.PAUSED -> 4
            Scene3DMode.CONNECTED -> 2
            Scene3DMode.DISCONNECTED -> 0
        }
        val reverseDir = mode == Scene3DMode.DOWNLOADING
        val trailSteps = if (mode == Scene3DMode.UPLOADING || mode == Scene3DMode.DOWNLOADING) 5 else 2
        for (i in 0 until packetCount) {
            val rawT = (packetPhase + i.toFloat() / packetCount.toFloat()) % 1.0f
            val t = if (reverseDir) 1.0f - rawT else rawT
            val px = lerp(phonePosX + 0.25f, pcPosX - 0.30f, t)
            val arcLift = sin(t * PI.toFloat()) * 0.85f
            val py = lerp(phonePosY, pcPosY, t) + arcLift
            val pz = lerp(phonePosZ, pcPosZ, t) + sin(t * PI.toFloat()) * 0.32f

            val pulseScale = if (mode == Scene3DMode.PAUSED) {
                0.75f + 0.2f * sin(simTime * 3.5f + i)
            } else {
                0.90f + 0.28f * sin(t * PI.toFloat())
            }

            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, px, py, pz)
            Matrix.rotateM(modelMatrix, 0, simTime * 150f + i * 55f, 0.5f, 1f, 0.3f)
            Matrix.scaleM(modelMatrix, 0, pulseScale, pulseScale, pulseScale)
            drawMesh(
                packetMesh,
                accentR, accentG, accentB,
                accentR * 0.95f, accentG * 0.95f, accentB * 0.95f
            )

            // Glowing particle comet trail behind each flying packet
            for (k in 1..trailSteps) {
                val lag = k * 0.026f
                val trailRawT = rawT - lag
                if (trailRawT <= 0.01f) continue
                val tt = if (reverseDir) 1.0f - trailRawT else trailRawT
                val tx = lerp(phonePosX + 0.25f, pcPosX - 0.30f, tt)
                val ty = lerp(phonePosY, pcPosY, tt) + sin(tt * PI.toFloat()) * 0.85f
                val tz = lerp(phonePosZ, pcPosZ, tt) + sin(tt * PI.toFloat()) * 0.32f
                val decay = 1.0f - (k.toFloat() / (trailSteps + 1).toFloat())
                val trailScale = pulseScale * (0.58f * decay)

                Matrix.setIdentityM(modelMatrix, 0)
                Matrix.translateM(modelMatrix, 0, tx, ty, tz)
                Matrix.rotateM(modelMatrix, 0, simTime * 180f + k * 35f, 1f, 0.6f, 0.2f)
                Matrix.scaleM(modelMatrix, 0, trailScale, trailScale, trailScale)
                drawMesh(
                    packetMesh,
                    accentR * decay, accentG * decay, accentB * decay,
                    accentR * decay * 1.1f, accentG * decay * 1.1f, accentB * decay * 1.1f
                )
            }
        }

        // --- Render Ambient 3D Space Crystals ---
        for (i in 0 until dustCount) {
            val dx = dustCoords[i * 3]
            val dy = dustCoords[i * 3 + 1] + sin(simTime * dustSpeeds[i] + i) * 0.18f
            val dz = dustCoords[i * 3 + 2]
            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, dx, dy, dz)
            Matrix.rotateM(modelMatrix, 0, simTime * 35f + i * 20f, 1f, 1f, 0f)
            drawMesh(dustMesh, 0.25f, 0.65f, 0.95f, 0.12f, 0.32f, 0.52f)
        }
    }

    private fun drawMesh(
        mesh: Mesh3D,
        baseR: Float, baseG: Float, baseB: Float,
        emR: Float, emG: Float, emB: Float
    ) {
        Matrix.multiplyMM(tempMatrix, 0, viewMatrix, 0, modelMatrix, 0)
        Matrix.multiplyMM(mvpMatrix, 0, projMatrix, 0, tempMatrix, 0)

        GLES20.glUniformMatrix4fv(mUniMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniformMatrix4fv(mUniModel, 1, false, modelMatrix, 0)
        GLES20.glUniform3f(mUniColor, baseR, baseG, baseB)
        GLES20.glUniform3f(mUniEmissive, emR, emG, emB)

        val stride = 6 * 4
        mesh.vertexBuffer.position(0)
        GLES20.glEnableVertexAttribArray(mAttrPos)
        GLES20.glVertexAttribPointer(mAttrPos, 3, GLES20.GL_FLOAT, false, stride, mesh.vertexBuffer)

        mesh.vertexBuffer.position(3)
        GLES20.glEnableVertexAttribArray(mAttrNorm)
        GLES20.glVertexAttribPointer(mAttrNorm, 3, GLES20.GL_FLOAT, false, stride, mesh.vertexBuffer)

        mesh.indexBuffer.position(0)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, mesh.indexCount, GLES20.GL_UNSIGNED_SHORT, mesh.indexBuffer)

        GLES20.glDisableVertexAttribArray(mAttrPos)
        GLES20.glDisableVertexAttribArray(mAttrNorm)
    }

    private fun drawFloorGrid(mode: Scene3DMode) {
        GLES20.glUseProgram(lineProgram)
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.multiplyMM(tempMatrix, 0, viewMatrix, 0, modelMatrix, 0)
        Matrix.multiplyMM(mvpMatrix, 0, projMatrix, 0, tempMatrix, 0)

        GLES20.glUniformMatrix4fv(lUniMvp, 1, false, mvpMatrix, 0)
        when (mode) {
            Scene3DMode.UPLOADING -> GLES20.glUniform3f(lUniColor, 0.00f, 0.85f, 0.55f)
            Scene3DMode.PAUSED -> GLES20.glUniform3f(lUniColor, 0.95f, 0.72f, 0.18f)
            Scene3DMode.DISCONNECTED -> GLES20.glUniform3f(lUniColor, 0.45f, 0.38f, 0.85f)
            else -> GLES20.glUniform3f(lUniColor, 0.00f, 0.78f, 1.00f)
        }
        GLES20.glUniform1f(lUniAlpha, 0.34f)
        GLES20.glUniform1f(lUniFadeRadius, 9.5f)
        GLES20.glLineWidth(1.5f)

        floorGridBuffer.position(0)
        GLES20.glEnableVertexAttribArray(lAttrPos)
        GLES20.glVertexAttribPointer(lAttrPos, 3, GLES20.GL_FLOAT, false, 3 * 4, floorGridBuffer)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, floorGridVertexCount)
        GLES20.glDisableVertexAttribArray(lAttrPos)
    }

    private fun drawBridgeArc(mode: Scene3DMode, glow: Float) {
        val phonePosX = -1.23f
        val phonePosY = 0.08f + sin(simTime * 1.3f) * 0.09f
        val phonePosZ = 0.20f
        val pcPosX = 1.18f
        val pcPosY = 0.14f + cos(simTime * 1.1f) * 0.07f
        val pcPosZ = -0.15f

        bridgeArcBuffer.position(0)
        bridgeFilamentBuffer.position(0)
        val waveFreq = if (mode == Scene3DMode.UPLOADING || mode == Scene3DMode.DOWNLOADING) 5.5f else 2.2f
        val waveAmp = if (mode == Scene3DMode.UPLOADING || mode == Scene3DMode.DOWNLOADING) 0.08f else 0.035f
        for (i in 0..bridgeArcSteps) {
            val t = i.toFloat() / bridgeArcSteps.toFloat()
            val x = lerp(phonePosX, pcPosX, t)
            val y = lerp(phonePosY, pcPosY, t) + sin(t * PI.toFloat()) * 0.85f
            val z = lerp(phonePosZ, pcPosZ, t) + sin(t * PI.toFloat()) * 0.32f
            bridgeArcBuffer.put(x)
            bridgeArcBuffer.put(y)
            bridgeArcBuffer.put(z)

            val envelope = sin(t * PI.toFloat())
            val wave = sin(t * PI.toFloat() * 4f - simTime * waveFreq) * waveAmp * envelope
            bridgeFilamentBuffer.put(x)
            bridgeFilamentBuffer.put(y + wave)
            bridgeFilamentBuffer.put(z + cos(t * PI.toFloat() * 3f + simTime * waveFreq) * waveAmp * 0.7f * envelope)
        }
        bridgeArcBuffer.position(0)
        bridgeFilamentBuffer.position(0)

        GLES20.glUseProgram(lineProgram)
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.multiplyMM(tempMatrix, 0, viewMatrix, 0, modelMatrix, 0)
        Matrix.multiplyMM(mvpMatrix, 0, projMatrix, 0, tempMatrix, 0)

        GLES20.glUniformMatrix4fv(lUniMvp, 1, false, mvpMatrix, 0)
        when (mode) {
            Scene3DMode.DISCONNECTED -> GLES20.glUniform3f(lUniColor, 0.90f, 0.26f, 0.34f)
            Scene3DMode.PAUSED -> GLES20.glUniform3f(lUniColor, 1.00f, 0.78f, 0.16f)
            Scene3DMode.UPLOADING -> GLES20.glUniform3f(lUniColor, 0.00f, 0.95f, 0.55f)
            else -> GLES20.glUniform3f(lUniColor, 0.00f, 0.90f, 1.00f)
        }
        GLES20.glUniform1f(lUniAlpha, (0.35f + glow * 0.55f).coerceIn(0.2f, 0.95f))
        GLES20.glUniform1f(lUniFadeRadius, 20f)
        GLES20.glLineWidth(3.4f)

        GLES20.glEnableVertexAttribArray(lAttrPos)
        GLES20.glVertexAttribPointer(lAttrPos, 3, GLES20.GL_FLOAT, false, 3 * 4, bridgeArcBuffer)
        GLES20.glDrawArrays(GLES20.GL_LINE_STRIP, 0, bridgeArcSteps + 1)

        if (mode != Scene3DMode.DISCONNECTED) {
            GLES20.glUniform3f(lUniColor, 0.68f, 0.95f, 1.00f)
            GLES20.glUniform1f(lUniAlpha, (0.24f + glow * 0.38f).coerceIn(0.15f, 0.72f))
            GLES20.glLineWidth(1.8f)
            GLES20.glVertexAttribPointer(lAttrPos, 3, GLES20.GL_FLOAT, false, 3 * 4, bridgeFilamentBuffer)
            GLES20.glDrawArrays(GLES20.GL_LINE_STRIP, 0, bridgeArcSteps + 1)
        }
        GLES20.glDisableVertexAttribArray(lAttrPos)
    }

    private fun buildFloorGrid() {
        val halfSpan = 8.4f
        val step = 0.70f
        val y = -1.45f
        val lines = ArrayList<Float>(1024)
        var v = -halfSpan
        while (v <= halfSpan + 0.01f) {
            // Line along Z
            lines.add(v); lines.add(y); lines.add(-halfSpan)
            lines.add(v); lines.add(y); lines.add(halfSpan)
            // Line along X
            lines.add(-halfSpan); lines.add(y); lines.add(v)
            lines.add(halfSpan); lines.add(y); lines.add(v)
            v += step
        }
        floorGridVertexCount = lines.size / 3
        floorGridBuffer = ByteBuffer
            .allocateDirect(lines.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                for (f in lines) put(f)
                position(0)
            }
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun createBoxMesh(w: Float, h: Float, d: Float): Mesh3D {
        val hx = w * 0.5f
        val hy = h * 0.5f
        val hz = d * 0.5f
        val verts = floatArrayOf(
            // Front (+Z)
            -hx, -hy, hz, 0f, 0f, 1f,
             hx, -hy, hz, 0f, 0f, 1f,
             hx,  hy, hz, 0f, 0f, 1f,
            -hx,  hy, hz, 0f, 0f, 1f,
            // Back (-Z)
             hx, -hy, -hz, 0f, 0f, -1f,
            -hx, -hy, -hz, 0f, 0f, -1f,
            -hx,  hy, -hz, 0f, 0f, -1f,
             hx,  hy, -hz, 0f, 0f, -1f,
            // Top (+Y)
            -hx,  hy,  hz, 0f, 1f, 0f,
             hx,  hy,  hz, 0f, 1f, 0f,
             hx,  hy, -hz, 0f, 1f, 0f,
            -hx,  hy, -hz, 0f, 1f, 0f,
            // Bottom (-Y)
            -hx, -hy, -hz, 0f, -1f, 0f,
             hx, -hy, -hz, 0f, -1f, 0f,
             hx, -hy,  hz, 0f, -1f, 0f,
            -hx, -hy,  hz, 0f, -1f, 0f,
            // Right (+X)
             hx, -hy,  hz, 1f, 0f, 0f,
             hx, -hy, -hz, 1f, 0f, 0f,
             hx,  hy, -hz, 1f, 0f, 0f,
             hx,  hy,  hz, 1f, 0f, 0f,
            // Left (-X)
            -hx, -hy, -hz, -1f, 0f, 0f,
            -hx, -hy,  hz, -1f, 0f, 0f,
            -hx,  hy,  hz, -1f, 0f, 0f,
            -hx,  hy, -hz, -1f, 0f, 0f
        )
        val idx = shortArrayOf(
            0, 1, 2, 0, 2, 3,
            4, 5, 6, 4, 6, 7,
            8, 9, 10, 8, 10, 11,
            12, 13, 14, 12, 14, 15,
            16, 17, 18, 16, 18, 19,
            20, 21, 22, 20, 22, 23
        )
        return Mesh3D(verts, idx)
    }

    private fun createTorusMesh(majorR: Float, minorR: Float, segs: Int, tubeSegs: Int): Mesh3D {
        val verts = ArrayList<Float>((segs + 1) * (tubeSegs + 1) * 6)
        val idx = ArrayList<Short>(segs * tubeSegs * 6)

        for (i in 0..segs) {
            val u = (i.toFloat() / segs) * 2f * PI.toFloat()
            val cu = cos(u)
            val su = sin(u)
            for (j in 0..tubeSegs) {
                val v = (j.toFloat() / tubeSegs) * 2f * PI.toFloat()
                val cv = cos(v)
                val sv = sin(v)

                val x = (majorR + minorR * cv) * cu
                val y = (majorR + minorR * cv) * su
                val z = minorR * sv

                val nx = cv * cu
                val ny = cv * su
                val nz = sv

                verts.add(x); verts.add(y); verts.add(z)
                verts.add(nx); verts.add(ny); verts.add(nz)
            }
        }

        val stride = tubeSegs + 1
        for (i in 0 until segs) {
            for (j in 0 until tubeSegs) {
                val a = (i * stride + j).toShort()
                val b = ((i + 1) * stride + j).toShort()
                val c = ((i + 1) * stride + (j + 1)).toShort()
                val d = (i * stride + (j + 1)).toShort()
                idx.add(a); idx.add(b); idx.add(c)
                idx.add(a); idx.add(c); idx.add(d)
            }
        }
        return Mesh3D(verts.toFloatArray(), idx.toShortArray())
    }

    private fun createOctahedronMesh(r: Float): Mesh3D {
        val top = floatArrayOf(0f, r, 0f)
        val bot = floatArrayOf(0f, -r, 0f)
        val front = floatArrayOf(0f, 0f, r)
        val right = floatArrayOf(r, 0f, 0f)
        val back = floatArrayOf(0f, 0f, -r)
        val left = floatArrayOf(-r, 0f, 0f)

        val faces = arrayOf(
            arrayOf(top, front, right),
            arrayOf(top, right, back),
            arrayOf(top, back, left),
            arrayOf(top, left, front),
            arrayOf(bot, right, front),
            arrayOf(bot, back, right),
            arrayOf(bot, left, back),
            arrayOf(bot, front, left)
        )

        val verts = FloatArray(faces.size * 3 * 6)
        val idx = ShortArray(faces.size * 3)
        var vPtr = 0
        var iPtr = 0

        for (face in faces) {
            val a = face[0]
            val b = face[1]
            val c = face[2]
            val ux = b[0] - a[0]; val uy = b[1] - a[1]; val uz = b[2] - a[2]
            val vx = c[0] - a[0]; val vy = c[1] - a[1]; val vz = c[2] - a[2]
            var nx = uy * vz - uz * vy
            var ny = uz * vx - ux * vz
            var nz = ux * vy - uy * vx
            val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
            nx /= len; ny /= len; nz /= len

            for (p in face) {
                verts[vPtr++] = p[0]; verts[vPtr++] = p[1]; verts[vPtr++] = p[2]
                verts[vPtr++] = nx; verts[vPtr++] = ny; verts[vPtr++] = nz
                idx[iPtr] = iPtr.toShort()
                iPtr++
            }
        }
        return Mesh3D(verts, idx)
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        return shader
    }

    private fun createProgram(vertexSource: String, fragmentSource: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        return prog
    }

    companion object {
        private const val MESH_VERTEX_SHADER = """
            uniform mat4 uMvpMatrix;
            uniform mat4 uModelMatrix;
            attribute vec3 aPosition;
            attribute vec3 aNormal;
            varying vec3 vWorldPos;
            varying vec3 vNormal;

            void main() {
                vec4 worldPos = uModelMatrix * vec4(aPosition, 1.0);
                vWorldPos = worldPos.xyz;
                vNormal = normalize((uModelMatrix * vec4(aNormal, 0.0)).xyz);
                gl_Position = uMvpMatrix * vec4(aPosition, 1.0);
            }
        """

        private const val MESH_FRAGMENT_SHADER = """
            precision mediump float;
            uniform vec3 uBaseColor;
            uniform vec3 uEmissive;
            uniform vec3 uCameraPos;
            uniform vec3 uLightPos;
            uniform vec3 uFogColor;
            varying vec3 vWorldPos;
            varying vec3 vNormal;

            void main() {
                vec3 N = normalize(vNormal);
                vec3 V = normalize(uCameraPos - vWorldPos);
                vec3 L = normalize(uLightPos - vWorldPos);
                vec3 H = normalize(L + V);

                float diff = max(dot(N, L), 0.0);
                float rimDiff = max(dot(N, normalize(vec3(-2.5, 1.0, -2.0))), 0.0) * 0.45;
                float spec = pow(max(dot(N, H), 0.0), 32.0) * 0.75;
                float fresnel = pow(1.0 - max(dot(N, V), 0.0), 2.4);

                vec3 lit = uBaseColor * (0.28 + diff * 0.85 + rimDiff)
                         + vec3(0.45, 0.85, 1.0) * spec
                         + uEmissive * (0.80 + fresnel * 0.90)
                         + vec3(0.0, 0.72, 1.0) * fresnel * 0.38;

                float dist = length(uCameraPos - vWorldPos);
                float fog = clamp((dist - 5.5) / 14.0, 0.0, 1.0);
                vec3 finalColor = mix(lit, uFogColor, fog);
                gl_FragColor = vec4(clamp(finalColor, 0.0, 1.0), 1.0);
            }
        """

        private const val LINE_VERTEX_SHADER = """
            uniform mat4 uMvpMatrix;
            attribute vec3 aPosition;
            varying vec3 vPos;

            void main() {
                vPos = aPosition;
                gl_Position = uMvpMatrix * vec4(aPosition, 1.0);
            }
        """

        private const val LINE_FRAGMENT_SHADER = """
            precision mediump float;
            uniform vec3 uColor;
            uniform float uAlpha;
            uniform float uFadeRadius;
            varying vec3 vPos;

            void main() {
                float d = length(vPos.xz);
                float fade = 1.0 - smoothstep(uFadeRadius * 0.30, uFadeRadius, d);
                gl_FragColor = vec4(uColor, uAlpha * fade);
            }
        """
    }
}
