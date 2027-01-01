package com.excellence.assistant.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.excellence.assistant.R
import com.excellence.assistant.ai.AiController
import com.excellence.assistant.gallery.GalleryController
import com.excellence.assistant.gallery.GalleryIndexService
import com.excellence.assistant.gallery.GalleryProgress
import com.excellence.assistant.gallery.GallerySearcher
import com.excellence.assistant.memory.ExDatabase
import com.excellence.assistant.memory.GalleryEntity
import com.excellence.assistant.memory.GalleryRepository
import com.excellence.assistant.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class GalleryActivity : AppCompatActivity() {

    private val repo by lazy { GalleryRepository(ExDatabase.get(this)) }
    private val settings by lazy { SettingsStore(this) }
    private val ai by lazy { AiController(this) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val executor: ExecutorService = Executors.newFixedThreadPool(2)
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var btnIndex: Button
    private lateinit var btnSearch: ImageButton
    private lateinit var etQuery: EditText
    private lateinit var pbIndex: ProgressBar
    private lateinit var tvIndexProgress: TextView
    private lateinit var tvEmpty: TextView

    private val adapter = GalleryAdapter(executor)

    private val poll = object : Runnable {
        override fun run() {
            updateProgressUi()
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_gallery)
        btnIndex = findViewById(R.id.btnIndex)
        btnSearch = findViewById(R.id.btnGallerySearch)
        etQuery = findViewById(R.id.etGalleryQuery)
        pbIndex = findViewById(R.id.pbIndex)
        tvIndexProgress = findViewById(R.id.tvIndexProgress)
        tvEmpty = findViewById(R.id.tvGalleryEmpty)

        val rv = findViewById<RecyclerView>(R.id.rvGallery)
        rv.layoutManager = GridLayoutManager(this, 2)
        rv.adapter = adapter

        findViewById<Button>(R.id.btnGrantPhotosG).setOnClickListener {
            requestPermissions(arrayOf(photosPermission()), 110)
        }
        btnIndex.setOnClickListener { toggleIndexing() }
        btnSearch.setOnClickListener { search() }
        etQuery.setOnEditorActionListener { _, _, _ -> search(); true }

        handler.post(poll)
    }

    override fun onDestroy() {
        handler.removeCallbacks(poll)
        executor.shutdown()
        super.onDestroy()
    }

    private fun photosPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun toggleIndexing() {
        if (!hasPhotoPermission()) {
            Toast.makeText(this, "Grant photo access first.", Toast.LENGTH_SHORT).show()
            requestPermissions(arrayOf(photosPermission()), 110)
            return
        }
        if (!GalleryController.running) {
            GalleryController.paused = false
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(
                    android.content.Intent(this, GalleryIndexService::class.java)
                )
            } else {
                startService(android.content.Intent(this, GalleryIndexService::class.java))
            }
            Toast.makeText(this, "Indexing started in small batches.", Toast.LENGTH_SHORT).show()
        } else {
            GalleryController.paused = !GalleryController.paused
            if (!GalleryController.paused) {
                // Resuming after a Wi-Fi stop means the user accepts mobile data.
                GalleryController.dataAccepted = true
            }
            Toast.makeText(
                this,
                if (GalleryController.paused) "Indexing paused." else "Indexing resumed.",
                Toast.LENGTH_SHORT
            ).show()
        }
        updateProgressUi()
    }

    private fun hasPhotoPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, photosPermission()) ==
            PackageManager.PERMISSION_GRANTED

    private fun updateProgressUi() {
        val running = GalleryController.running
        btnIndex.text = when {
            !running && GalleryProgress.processed > 0 -> "Index again"
            !running -> "Start indexing"
            GalleryController.paused -> "Resume"
            else -> "Pause"
        }
        pbIndex.max = GalleryProgress.total.coerceAtLeast(1)
        pbIndex.progress = GalleryProgress.processed
        tvIndexProgress.text = "${GalleryProgress.processed}/${GalleryProgress.total}"
    }

    private fun search() {
        val query = etQuery.text.toString().trim()
        if (query.isEmpty()) return
        scope.launch {
            val items = repo.all()
            val ranked = if (settings.hasApiKey) {
                GallerySearcher.rank(items, ai.expandQuerySuspend(query))
            } else {
                GallerySearcher.rank(items, query)
            }
            withContext(Dispatchers.Main) {
                adapter.submit(ranked)
                tvEmpty.visibility = if (ranked.isEmpty()) View.VISIBLE else View.GONE
                tvEmpty.text = if (items.isEmpty()) "No indexed photos yet." else "No matches."
            }
        }
    }
}

class GalleryAdapter(private val executor: ExecutorService) :
    RecyclerView.Adapter<GalleryAdapter.VH>() {

    private val items = mutableListOf<GalleryEntity>()

    fun submit(list: List<GalleryEntity>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val image: ImageView = view.findViewById(R.id.ivGallery)
        val caption: TextView = view.findViewById(R.id.tvGalleryCaption)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_gallery, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.caption.text = item.caption
        holder.image.setImageBitmap(null)
        holder.image.tag = item.uri
        executor.execute {
            val bitmap = decode(holder.image.context, item.uri)
            holder.image.post {
                if (holder.image.tag == item.uri && bitmap != null) {
                    holder.image.setImageBitmap(bitmap)
                }
            }
        }
    }

    override fun getItemCount(): Int = items.size

    private fun decode(context: android.content.Context, uriString: String): Bitmap? {
        return try {
            val uri = Uri.parse(uriString)
            context.contentResolver.openInputStream(uri)?.use { input ->
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeStream(input, null, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 256 || bounds.outHeight / sample > 256) sample *= 2
                context.contentResolver.openInputStream(uri)?.use { input2 ->
                    BitmapFactory.decodeStream(
                        input2, null,
                        BitmapFactory.Options().apply { inSampleSize = sample }
                    )
                }
            }
        } catch (e: Exception) {
            null
        }
    }
}
