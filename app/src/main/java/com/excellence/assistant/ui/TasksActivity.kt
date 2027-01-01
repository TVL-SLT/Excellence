package com.excellence.assistant.ui

import android.app.AlertDialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.excellence.assistant.R
import com.excellence.assistant.memory.ExDatabase
import com.excellence.assistant.memory.MemoryRepository
import com.excellence.assistant.memory.TaskEntity
import com.excellence.assistant.util.Util
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TasksActivity : AppCompatActivity() {

    private val repo by lazy { MemoryRepository(ExDatabase.get(this)) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val fmt = SimpleDateFormat("EEE, d MMM · HH:mm", Locale.getDefault())

    private val adapter = TaskAdapter(
        onToggle = { id, done ->
            scope.launch {
                repo.setTaskDone(id, done)
                load()
            }
        },
        onDelete = { id ->
            scope.launch {
                repo.deleteTask(id)
                load()
            }
        }
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tasks)
        val rv = findViewById<RecyclerView>(R.id.rvTasks)
        rv.layoutManager = LinearLayoutManager(this)
        rv.adapter = adapter

        findViewById<Button>(R.id.btnAddTask).setOnClickListener { addTask() }
        findViewById<Button>(R.id.btnTasksBrief).setOnClickListener { showBrief() }
        load()
    }

    private fun addTask() {
        val title = findViewById<EditText>(R.id.etTaskTitle).text.toString().trim()
        if (title.isEmpty()) return
        val dueText = findViewById<EditText>(R.id.etTaskDue).text.toString()
        scope.launch {
            repo.addTask(title, Util.parseDueText(dueText))
            withContext(Dispatchers.Main) {
                findViewById<EditText>(R.id.etTaskTitle).setText("")
                findViewById<EditText>(R.id.etTaskDue).setText("")
                load()
            }
        }
    }

    private fun load() {
        scope.launch {
            val list = repo.tasks()
            withContext(Dispatchers.Main) {
                adapter.submit(list)
                val empty = findViewById<TextView>(R.id.tvTasksEmpty)
                empty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun showBrief() {
        scope.launch {
            val tasks = repo.pendingTasks()
            val memories = repo.todayMemories()
            val sb = StringBuilder()
            sb.append("Pending tasks (").append(tasks.size).append(")\n")
            if (tasks.isEmpty()) sb.append("— none\n")
            else tasks.take(8).forEach {
                sb.append("• ").append(it.title)
                if (it.dueAt != null) sb.append("  (due ").append(fmt.format(Date(it.dueAt!!))).append(")")
                sb.append('\n')
            }
            sb.append("\nOne priority\n")
            sb.append(
                if (tasks.isNotEmpty()) "Finish: " + tasks.first().title
                else "Nothing pending."
            )
            withContext(Dispatchers.Main) {
                AlertDialog.Builder(this@TasksActivity)
                    .setTitle("Daily brief")
                    .setMessage(sb.toString())
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }
}

class TaskAdapter(
    private val onToggle: (Long, Boolean) -> Unit,
    private val onDelete: (Long) -> Unit
) : RecyclerView.Adapter<TaskAdapter.VH>() {

    private val items = mutableListOf<TaskEntity>()
    private val fmt = SimpleDateFormat("EEE, d MMM · HH:mm", Locale.getDefault())

    fun submit(list: List<TaskEntity>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val check: CheckBox = view.findViewById(R.id.cbTaskDone)
        val title: TextView = view.findViewById(R.id.tvTaskTitle)
        val due: TextView = view.findViewById(R.id.tvTaskDue)
        val delete: ImageButton = view.findViewById(R.id.btnTaskDelete)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_task, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.title.text = item.title
        holder.title.alpha = if (item.done) 0.4f else 1f
        holder.due.text = when {
            item.done -> "Done"
            item.dueAt != null -> "Due " + fmt.format(Date(item.dueAt!!))
            else -> ""
        }
        holder.check.setOnCheckedChangeListener(null)
        holder.check.isChecked = item.done
        holder.check.setOnCheckedChangeListener { _, checked -> onToggle(item.id, checked) }
        holder.delete.setOnClickListener { onDelete(item.id) }
    }

    override fun getItemCount(): Int = items.size
}
