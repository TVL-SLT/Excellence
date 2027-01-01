package com.excellence.assistant.ui

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.excellence.assistant.R
import com.excellence.assistant.ai.AiController
import com.excellence.assistant.memory.ExDatabase
import com.excellence.assistant.memory.ExtrasRepository
import com.excellence.assistant.memory.SkillEntity
import com.excellence.assistant.util.CrashLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Skills Builder: describe a skill in plain English → EX (Gemini) drafts a
 * structured skill (name, trigger, system prompt, steps, button label) →
 * preview card → Save. Skills are saved instructions/workflows on the phone,
 * honestly NOT new APK code. Chips appear in Chat; buttons live here.
 */
class SkillsTab(
    private val activity: AppCompatActivity,
    private val host: TabHost
) {

    private class SkillAdapter(
        private val onUse: (SkillEntity) -> Unit,
        private val onEdit: (SkillEntity) -> Unit,
        private val onDuplicate: (SkillEntity) -> Unit,
        private val onDelete: (SkillEntity) -> Unit,
        private val onExport: (SkillEntity) -> Unit
    ) : RecyclerView.Adapter<SkillAdapter.VH>() {

        private val items = mutableListOf<SkillEntity>()

        fun submit(list: List<SkillEntity>) {
            items.clear()
            items.addAll(list)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_skill, parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val skill = items[position]
            holder.name.text = skill.buttonLabel.ifBlank { skill.name }
            val meta = buildString {
                append(skill.type.replaceFirstChar { it.uppercase() })
                if (skill.triggerPhrase.isNotBlank()) append(" · trigger: “${skill.triggerPhrase}”")
                append(" · stored on this phone")
            }
            holder.meta.text = meta
            val steps = ExtrasRepository.parseSteps(skill.steps)
            holder.prompt.text = when {
                skill.prompt.isNotBlank() -> skill.prompt
                steps.isNotEmpty() -> steps.joinToString("\n") { "• $it" }
                else -> "Saved skill"
            }
            holder.use.setOnClickListener { onUse(skill) }
            holder.edit.setOnClickListener { onEdit(skill) }
            holder.duplicate.setOnClickListener { onDuplicate(skill) }
            holder.export.setOnClickListener { onExport(skill) }
            holder.delete.setOnClickListener { onDelete(skill) }
        }

        override fun getItemCount(): Int = items.size

        class VH(view: View) : RecyclerView.ViewHolder(view) {
            val name: TextView = view.findViewById(R.id.tvSkillName)
            val meta: TextView = view.findViewById(R.id.tvSkillMeta)
            val prompt: TextView = view.findViewById(R.id.tvSkillPrompt)
            val use: Button = view.findViewById(R.id.btnSkillUse)
            val edit: Button = view.findViewById(R.id.btnSkillEdit)
            val duplicate: Button = view.findViewById(R.id.btnSkillDuplicate)
            val export: Button = view.findViewById(R.id.btnSkillExport)
            val delete: Button = view.findViewById(R.id.btnSkillDelete)
        }
    }

    private val extras by lazy { ExtrasRepository(ExDatabase.get(activity)) }
    private val ai by lazy { AiController(activity) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CrashLog.coroutineHandler())

    private var root: View? = null
    private var etDesc: EditText? = null
    private var tvStatus: TextView? = null
    private var tvEmpty: TextView? = null
    private var llPreview: LinearLayout? = null
    private var tvPreview: TextView? = null

    private var pendingSkill: SkillEntity? = null

    private val adapter = SkillAdapter(
        onUse = { skill -> host.useSkill(skill) },
        onEdit = { skill -> showEditDialog(skill) },
        onDuplicate = { skill -> duplicateSkill(skill) },
        onDelete = { skill -> confirmDelete(skill) },
        onExport = { skill -> exportSkill(skill) }
    )

    fun view(container: FrameLayout): View {
        root?.let { return it }
        val inflated = LayoutInflater.from(activity).inflate(R.layout.tab_skills, container, false)
        root = inflated
        etDesc = inflated.findViewById(R.id.etSkillDesc)
        tvStatus = inflated.findViewById(R.id.tvSkillStatus)
        tvEmpty = inflated.findViewById(R.id.tvSkillsEmpty)
        llPreview = inflated.findViewById(R.id.llSkillPreview)
        tvPreview = inflated.findViewById(R.id.tvSkillPreview)

        val rv = inflated.findViewById<RecyclerView>(R.id.rvSkills)
        rv.layoutManager = LinearLayoutManager(activity)
        rv.adapter = adapter
        rv.isNestedScrollingEnabled = false

        inflated.findViewById<Button>(R.id.btnCreateSkill).setOnClickListener { createSkill() }
        inflated.findViewById<Button>(R.id.btnSaveSkillPreview).setOnClickListener { savePreview() }
        inflated.findViewById<Button>(R.id.btnDiscardSkillPreview).setOnClickListener {
            pendingSkill = null
            llPreview?.visibility = View.GONE
            tvStatus?.text = "Discarded — nothing saved."
        }
        inflated.findViewById<Button>(R.id.btnImportSkills).setOnClickListener { showImportDialog() }

        load()
        return inflated
    }

    fun onShown() {
        load()
    }

    private fun load() {
        if (root == null) return
        scope.launch {
            try {
                extras.ensurePreloadedSkills()
                val skills = extras.skills()
                withContext(Dispatchers.Main) {
                    adapter.submit(skills)
                    tvEmpty?.visibility = if (skills.isEmpty()) View.VISIBLE else View.GONE
                }
            } catch (e: Exception) {
                CrashLog.log(e)
            }
        }
    }

    private fun createSkill() {
        val desc = etDesc?.text?.toString()?.trim().orEmpty()
        if (desc.isEmpty()) {
            toast("Describe the skill first — plain English is perfect.")
            return
        }
        tvStatus?.text = "EX is writing your skill…"
        llPreview?.visibility = View.GONE
        pendingSkill = null
        scope.launch {
            try {
                val instruction =
                    "You create EX skills for a friendly Nigerian personal assistant app. " +
                        "Turn the user's plain-English description into ONE structured skill and reply with JSON only (no markdown fences, no extra text) in exactly this shape:\n" +
                        "{\"name\":\"Short skill name\",\"triggerPhrase\":\"words the user can say/type to run it\",\"systemPrompt\":\"instructions EX follows when running this skill\",\"steps\":[\"optional workflow steps\"],\"buttonLabel\":\"Short button label\",\"type\":\"prompt\"}\n" +
                        "type is \"prompt\" for a written instruction, \"workflow\" when it chains steps such as open_app:WhatsApp, read_clipboard, rewrite:professional, calendar_today, summarise_notifications, copy_result, share_result, or \"command\" when it is mainly activated by its trigger phrase. " +
                        "Keep the system prompt short and practical. Skills are saved instructions, not code."
                val result = ai.simpleAsk(
                    systemExtra = instruction,
                    userText = desc,
                    includeMemories = false
                )
                withContext(Dispatchers.Main) {
                    when {
                        result.error != null -> {
                            tvStatus?.text = "Couldn't create the skill: ${result.error}"
                        }
                        result.text.isNullOrBlank() -> {
                            tvStatus?.text = "EX returned nothing. Check your API key in Settings, then try again."
                        }
                        else -> {
                            val parsed = parseSkillJson(result.text)
                            if (parsed == null) {
                                tvStatus?.text = "EX replied, but not in skill format. Try describing it again, simpler."
                            } else {
                                pendingSkill = parsed
                                tvPreview?.text = formatSkill(parsed)
                                llPreview?.visibility = View.VISIBLE
                                tvStatus?.text = "Preview ready — tap Save Skill to keep it on this phone."
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                CrashLog.log(e)
                tvStatus?.text = "Skill creation failed inside EX: ${e.message}"
            }
        }
    }

    private fun parseSkillJson(text: String): SkillEntity? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try {
            val obj = JSONObject(text.substring(start, end + 1))
            val skill = ExtrasRepository.skillFromJson(obj)
            if (skill.name.isBlank() && skill.prompt.isBlank()) null else skill
        } catch (e: Exception) {
            CrashLog.log(e)
            null
        }
    }

    private fun formatSkill(skill: SkillEntity): String {
        val steps = ExtrasRepository.parseSteps(skill.steps)
        return buildString {
            append("Name: ").append(skill.name).append('\n')
            append("Button: ").append(skill.buttonLabel.ifBlank { skill.name }).append('\n')
            append("Type: ").append(skill.type).append('\n')
            if (skill.triggerPhrase.isNotBlank()) {
                append("Trigger: “").append(skill.triggerPhrase).append("”\n")
            }
            if (skill.prompt.isNotBlank()) {
                append("\nInstructions:\n").append(skill.prompt).append('\n')
            }
            if (steps.isNotEmpty()) {
                append("\nSteps:\n")
                steps.forEach { append("• ").append(it).append('\n') }
            }
        }.trim()
    }

    private fun savePreview() {
        val skill = pendingSkill ?: return
        scope.launch {
            try {
                extras.addSkill(skill.copy(createdAt = System.currentTimeMillis()))
                withContext(Dispatchers.Main) {
                    pendingSkill = null
                    llPreview?.visibility = View.GONE
                    etDesc?.setText("")
                    tvStatus?.text = "Saved “${skill.buttonLabel.ifBlank { skill.name }}” — use it here with Use, or as a chip in Chat."
                    load()
                }
            } catch (e: Exception) {
                CrashLog.log(e)
                tvStatus?.text = "Couldn't save inside EX: ${e.message}"
            }
        }
    }

    private fun duplicateSkill(skill: SkillEntity) {
        scope.launch {
            try {
                extras.addSkill(
                    skill.copy(
                        id = 0,
                        name = skill.name + " copy",
                        buttonLabel = (skill.buttonLabel.ifBlank { skill.name } + " copy"),
                        createdAt = System.currentTimeMillis()
                    )
                )
                withContext(Dispatchers.Main) {
                    toast("Duplicated “${skill.name}”.")
                    load()
                }
            } catch (e: Exception) {
                CrashLog.log(e)
            }
        }
    }

    private fun confirmDelete(skill: SkillEntity) {
        try {
            AlertDialog.Builder(activity)
                .setTitle("Delete skill?")
                .setMessage("Delete “${skill.name}”? This only removes the saved skill on this phone.")
                .setPositiveButton("Delete") { _, _ ->
                    scope.launch {
                        try {
                            extras.deleteSkill(skill.id)
                            withContext(Dispatchers.Main) {
                                toast("Deleted.")
                                load()
                            }
                        } catch (e: Exception) {
                            CrashLog.log(e)
                        }
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun exportSkill(skill: SkillEntity) {
        try {
            val jsonText = try {
                ExtrasRepository.skillToJson(skill).toString(2)
            } catch (e: Exception) {
                ExtrasRepository.skillToJson(skill).toString()
            }
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("EX skill", jsonText))
            toast("Skill JSON copied — paste it into Import on this/another phone.")
        } catch (e: Exception) {
            CrashLog.log(e)
            toast("Export failed inside EX.")
        }
    }

    private fun showImportDialog() {
        val input = EditText(activity).apply {
            hint = "Paste skill JSON here…"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 4
        }
        try {
            AlertDialog.Builder(activity)
                .setTitle("Import skill JSON")
                .setMessage("Matches the Export format: one skill object, or a list of them.")
                .setView(input)
                .setPositiveButton("Import") { _, _ ->
                    val parsed = ExtrasRepository.skillFromJsonText(input.text.toString())
                    if (parsed.isNullOrEmpty()) {
                        toast("That didn't look like skill JSON.")
                        return@setPositiveButton
                    }
                    scope.launch {
                        try {
                            parsed.forEach { extras.addSkill(it) }
                            withContext(Dispatchers.Main) {
                                toast("Imported ${parsed.size} skill(s).")
                                load()
                            }
                        } catch (e: Exception) {
                            CrashLog.log(e)
                        }
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun showEditDialog(skill: SkillEntity) {
        fun field(hint: String, value: String, multiline: Boolean = false): EditText =
            EditText(activity).apply {
                this.hint = hint
                setText(value)
                if (multiline) {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    minLines = 3
                } else {
                    inputType = InputType.TYPE_CLASS_TEXT
                }
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }

        val nameField = field("Name", skill.name)
        val triggerField = field("Trigger phrase", skill.triggerPhrase)
        val buttonField = field("Button label", skill.buttonLabel)
        val typeField = field("Type: prompt / workflow / command", skill.type)
        val promptField = field("System prompt / instructions", skill.prompt, multiline = true)
        val stepsField = field(
            "Workflow steps (one per line)",
            ExtrasRepository.parseSteps(skill.steps).joinToString("\n"),
            multiline = true
        )

        val layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(nameField)
            addView(triggerField)
            addView(buttonField)
            addView(typeField)
            addView(promptField)
            addView(stepsField)
        }

        try {
            AlertDialog.Builder(activity)
                .setTitle("Edit skill")
                .setView(layout)
                .setPositiveButton("Save") { _, _ ->
                    val stepsList = stepsField.text.toString().split("\n")
                        .map { it.trim() }.filter { it.isNotEmpty() }
                    val updated = skill.copy(
                        name = nameField.text.toString().trim().ifBlank { skill.name },
                        triggerPhrase = triggerField.text.toString().trim(),
                        buttonLabel = buttonField.text.toString().trim()
                            .ifBlank { nameField.text.toString().trim() },
                        type = typeField.text.toString().trim().lowercase().ifBlank { "prompt" },
                        prompt = promptField.text.toString().trim(),
                        steps = ExtrasRepository.stepsJson(stepsList)
                    )
                    scope.launch {
                        try {
                            extras.updateSkill(updated)
                            withContext(Dispatchers.Main) {
                                toast("Skill saved.")
                                load()
                            }
                        } catch (e: Exception) {
                            CrashLog.log(e)
                        }
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }

    private fun dp(v: Int): Int = (v * activity.resources.displayMetrics.density).toInt()

    private fun toast(message: String) {
        try {
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            CrashLog.log(e)
        }
    }
}
