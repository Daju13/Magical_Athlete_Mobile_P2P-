package com.magicalathlete.p2p.ar

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import com.google.ar.core.Anchor
import com.google.ar.core.ArCoreApk
import com.google.ar.core.AugmentedImage
import com.google.ar.core.AugmentedImageDatabase
import com.google.ar.core.Config
import com.google.ar.core.Plane
import com.google.ar.core.TrackingState
import com.google.ar.sceneform.AnchorNode
import com.google.ar.sceneform.Node
import com.google.ar.sceneform.Sceneform
import com.google.ar.sceneform.math.Vector3
import com.google.ar.sceneform.rendering.Color as SceneColor
import com.google.ar.sceneform.rendering.MaterialFactory
import com.google.ar.sceneform.rendering.ModelRenderable
import com.google.ar.sceneform.rendering.ShapeFactory
import com.google.ar.sceneform.ux.ArFragment
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.util.concurrent.CompletableFuture

/**
 * Isolated AR proof of concept. This Activity is launched only after the user
 * explicitly selects AR mode and scans the Magical Athlete table QR code.
 * The traditional Wi-Fi Direct / game flow does not depend on this Activity.
 */
class ArTableActivity : FragmentActivity() {

    private lateinit var statusLabel: TextView
    private lateinit var fragmentContainer: FrameLayout
    private var arFragment: ArFragment? = null
    private var boardAnchorNode: AnchorNode? = null
    private var pendingBoardAnchor: Anchor? = null
    private var boardRenderables: BoardRenderables? = null
    private var boardLoading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (!Sceneform.isSupported(this)) {
            showMessageScreen(
                "Este dispositivo não oferece suporte gráfico necessário para a demonstração AR."
            )
            return
        }

        // ARCore must be checked before ArFragment attempts to create a Session.
        // This also records the official device-compatibility result instead of
        // letting an unsupported device crash during Activity startup.
        ArCoreApk.getInstance().checkAvailabilityAsync(this) { availability ->
            if (isFinishing || isDestroyed) return@checkAvailabilityAsync

            if (!availability.isSupported) {
                val reason = when (availability) {
                    ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE ->
                        "O Google ARCore não reconhece este modelo como dispositivo compatível."
                    ArCoreApk.Availability.UNKNOWN_ERROR,
                    ArCoreApk.Availability.UNKNOWN_TIMED_OUT ->
                        "Não foi possível confirmar a compatibilidade com o ARCore. Verifique a conexão e tente novamente."
                    else ->
                        "O ARCore não está disponível neste dispositivo."
                }
                val device = "${Build.MANUFACTURER} ${Build.MODEL} (device=${Build.DEVICE})"
                showMessageScreen(
                    "$reason\n\nDispositivo: $device\nAndroid: ${Build.VERSION.RELEASE}\nResultado ARCore: $availability\n\nO modo Tradicional continua disponível."
                )
                return@checkAvailabilityAsync
            }

            initializeArExperience()
        }
    }

    private fun initializeArExperience() {
        val root = FrameLayout(this).apply {
            setBackgroundColor(AndroidColor.rgb(8, 14, 28))
        }
        fragmentContainer = FrameLayout(this).apply {
            id = View.generateViewId()
        }
        root.addView(
            fragmentContainer,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(0x99080E1C.toInt())
        }
        statusLabel = TextView(this).apply {
            text = "Aponte a câmera para o QR Code impresso sobre a mesa. O tabuleiro será posicionado automaticamente."
            setTextColor(AndroidColor.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
        }
        overlay.addView(
            statusLabel,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        val closeButton = Button(this).apply {
            text = "VOLTAR"
            setOnClickListener { finish() }
        }
        overlay.addView(
            closeButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.END }
        )
        root.addView(
            overlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        )
        setContentView(root)

        val fragment = ArFragment()
        supportFragmentManager.beginTransaction()
            .add(fragmentContainer.id, fragment, AR_FRAGMENT_TAG)
            .commit()
        supportFragmentManager.executePendingTransactions()
        arFragment = fragment

        fragment.setOnSessionConfigurationListener { session, config ->
            config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL
            val imageDatabase = AugmentedImageDatabase(session)
            imageDatabase.addImage(
                AR_TABLE_IMAGE_NAME,
                createArMarkerBitmap(),
                AR_MARKER_WIDTH_METERS
            )
            config.augmentedImageDatabase = imageDatabase
        }
        fragment.setOnTapArPlaneListener { hitResult, plane, _ ->
            if (plane.type == Plane.Type.HORIZONTAL_UPWARD_FACING) {
                placeBoard(hitResult.createAnchor())
            }
        }
        // ArFragment creates its ArSceneView as part of its view lifecycle.
        // Accessing it immediately after the Fragment transaction can return null
        // on some devices / Android versions, crashing Activity startup.
        fragment.viewLifecycleOwnerLiveData.observe(this) { viewLifecycleOwner ->
            if (viewLifecycleOwner != null) {
                val sceneView = fragment.arSceneView ?: return@observe
                sceneView.scene.addOnUpdateListener {
                    detectTableMarker(fragment)
                }
            }
        }

        prepareBoardRenderables()
    }

    private fun prepareBoardRenderables() {
        if (boardLoading || boardRenderables != null) return
        boardLoading = true
        statusLabel.text = "Preparando o tabuleiro 3D..."

        val baseMaterial = MaterialFactory.makeOpaqueWithColor(
            this,
            SceneColor(AndroidColor.rgb(24, 34, 58))
        )
        val regularMaterial = MaterialFactory.makeOpaqueWithColor(
            this,
            SceneColor(AndroidColor.rgb(245, 226, 177))
        )
        val startMaterial = MaterialFactory.makeOpaqueWithColor(
            this,
            SceneColor(AndroidColor.rgb(83, 190, 117))
        )
        val finishMaterial = MaterialFactory.makeOpaqueWithColor(
            this,
            SceneColor(AndroidColor.rgb(235, 105, 130))
        )
        val accentMaterial = MaterialFactory.makeOpaqueWithColor(
            this,
            SceneColor(AndroidColor.rgb(76, 157, 220))
        )

        CompletableFuture.allOf(
            baseMaterial,
            regularMaterial,
            startMaterial,
            finishMaterial,
            accentMaterial
        ).thenRun {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                boardRenderables = BoardRenderables(
                    base = ShapeFactory.makeCube(
                        Vector3(0.70f, 0.035f, 0.59f),
                        Vector3.zero(),
                        baseMaterial.join()
                    ),
                    regular = ShapeFactory.makeCube(
                        Vector3(0.098f, 0.018f, 0.098f),
                        Vector3.zero(),
                        regularMaterial.join()
                    ),
                    start = ShapeFactory.makeCube(
                        Vector3(0.098f, 0.022f, 0.098f),
                        Vector3.zero(),
                        startMaterial.join()
                    ),
                    finish = ShapeFactory.makeCube(
                        Vector3(0.098f, 0.022f, 0.098f),
                        Vector3.zero(),
                        finishMaterial.join()
                    ),
                    accent = ShapeFactory.makeCube(
                        Vector3(0.098f, 0.022f, 0.098f),
                        Vector3.zero(),
                        accentMaterial.join()
                    )
                )
                boardLoading = false
                statusLabel.text =
                    "Tabuleiro pronto. Aponte a câmera para o QR Code impresso sobre a mesa."
                pendingBoardAnchor?.let { pendingAnchor ->
                    pendingBoardAnchor = null
                    placeBoard(pendingAnchor)
                }
            }
        }.exceptionally { error ->
            runOnUiThread {
                boardLoading = false
                statusLabel.text = "Não foi possível preparar o tabuleiro 3D."
                Toast.makeText(
                    this,
                    error.cause?.message ?: error.message ?: "Erro ao preparar o modelo",
                    Toast.LENGTH_LONG
                ).show()
            }
            null
        }
    }

    private fun detectTableMarker(fragment: ArFragment) {
        if (boardAnchorNode != null || pendingBoardAnchor != null) return
        val frame = fragment.arSceneView.arFrame ?: return
        frame.getUpdatedTrackables(AugmentedImage::class.java).forEach { image ->
            if (
                image.name == AR_TABLE_IMAGE_NAME &&
                image.trackingState == TrackingState.TRACKING
            ) {
                statusLabel.text = "QR Code reconhecido. Posicionando o tabuleiro na mesa..."
                placeBoard(image.createAnchor(image.centerPose))
                return
            }
        }
    }

    private fun placeBoard(anchor: Anchor) {
        val fragment = arFragment ?: return
        val renderables = boardRenderables
        if (renderables == null) {
            pendingBoardAnchor?.detach()
            pendingBoardAnchor = anchor
            statusLabel.text = "QR Code/superfície reconhecida. Aguarde o carregamento do tabuleiro 3D."
            return
        }
        pendingBoardAnchor = null

        boardAnchorNode?.let { oldNode ->
            oldNode.anchor = null
            oldNode.setParent(null)
        }

        val anchorNode = AnchorNode(anchor).apply {
            setParent(fragment.arSceneView.scene)
        }
        Node().apply {
            setParent(anchorNode)
            renderable = renderables.base
            localPosition = Vector3(0f, 0f, 0f)
        }

        // A 6 x 5 grid gives the prototype 30 individually raised spaces.
        // The first and last spaces are highlighted; the remaining spaces
        // alternate between paper and blue accents.
        for (index in 0 until 30) {
            val row = index / 6
            val columnInRow = index % 6
            val column = if (row % 2 == 0) columnInRow else 5 - columnInRow
            val x = (column - 2.5f) * 0.105f
            val z = (row - 2f) * 0.105f
            val renderable = when {
                index == 0 -> renderables.start
                index == 29 -> renderables.finish
                index % 5 == 0 -> renderables.accent
                else -> renderables.regular
            }
            Node().apply {
                setParent(anchorNode)
                this.renderable = renderable
                localPosition = Vector3(x, 0.028f, z)
            }
        }

        boardAnchorNode = anchorNode
        statusLabel.text =
            "Tabuleiro 3D posicionado na mesa. Toque em outra superfície para reposicioná-lo."
    }

    private fun createArMarkerBitmap(): Bitmap {
        val matrix = QRCodeWriter().encode(
            AR_TABLE_QR_PAYLOAD,
            BarcodeFormat.QR_CODE,
            560,
            560,
            mapOf(EncodeHintType.MARGIN to 2)
        )
        return Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until matrix.height) {
                for (x in 0 until matrix.width) {
                    setPixel(x, y, if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE)
                }
            }
        }
    }

    private fun showMessageScreen(message: String) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
            setBackgroundColor(AndroidColor.rgb(8, 14, 28))
        }
        root.addView(TextView(this).apply {
            text = message
            setTextColor(AndroidColor.WHITE)
            textSize = 17f
            gravity = Gravity.CENTER
        })
        root.addView(Button(this).apply {
            text = "INICIAR AR INDEPENDENTE"
            setOnClickListener {
                startActivity(android.content.Intent(this@ArTableActivity, IndependentArPrototypeActivity::class.java))
            }
        })
        root.addView(Button(this).apply {
            text = "DIAGNÓSTICO DA CÂMERA"
            setOnClickListener {
                startActivity(android.content.Intent(this@ArTableActivity, CameraDiagnosticsActivity::class.java))
            }
        })
        root.addView(Button(this).apply {
            text = "VOLTAR"
            setOnClickListener { finish() }
        })
        setContentView(root)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private data class BoardRenderables(
        val base: ModelRenderable,
        val regular: ModelRenderable,
        val start: ModelRenderable,
        val finish: ModelRenderable,
        val accent: ModelRenderable
    )

    companion object {
        private const val AR_FRAGMENT_TAG = "magical_athlete_ar_fragment"
        private const val AR_TABLE_IMAGE_NAME = "magical-athlete-table-qr"
        private const val AR_TABLE_QR_PAYLOAD = "MAGICAL-ATHLETE-AR-TABLE:V1"
        private const val AR_MARKER_WIDTH_METERS = 0.15f
    }
}
