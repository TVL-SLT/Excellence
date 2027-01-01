package com.excellence.assistant.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.excellence.assistant.R
import com.excellence.assistant.memory.ExDatabase
import com.excellence.assistant.memory.MemoryEntity
import com.excellence.assistant.memory.MemoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MemoriesActivity : AppCompatActivity() {

    private val repo by lazy { MemoryRepository(ExDatabase.get(this)) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val adapter = MemoryAdapter { id ->
        scope.launch {
            repo.deleteMemory(id)
            load()
        }
    }

    private lateinit var etSearch: EditText
    private lateinit var tvEmpty: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_memories)
        etSearch = findViewById(R.id.etMemSearch)
        tvEmpty = findViewById(R.id.tvMemEmpty)
        val rv = findViewById<RecyclerView>(R.id.rvMemories)
        rv.layoutManager = LinearLayoutManager(this)
        rv.adapter = adapter
        findViewById<ImageButton>(R.id.btnMemSearch).setOnClickListener { load() }
        etSearch.setOnEditorActionListener { _, _, _ -> load(); true }
        load()
    }

    private fun load() {
        val query = etSearch.text.toString()
        scope.launch {
            val list = repo.searchMemories(query)
            withContext(Dispatchers.Main) {
                adapter.submit(list)
                tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }
}

class MemoryAdapter(private val onDelete: (Long) -> Unit) :
    RecyclerView.Adapter<MemoryAdapter.VH>() {

    private val items = mutableListOf<MemoryEntity>()

    fun submit(list: List<MemoryEntity>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val text: TextView = view.findViewById(R.id.tvMemoryText)
        val delete: ImageButton = view.findViewById(R.id.btnMemoryDelete)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_memory, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.text.text = item.text
        holder.delete.setOnClickListener { onDelete(item.id) }
    }

    override fun getItemCount(): Int = items.size
}
