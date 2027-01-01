package com.excellence.assistant.memory

import org.json.JSONArray
import org.json.JSONObject

/**
 * Skills and locally-stored notifications. Everything stays on the phone.
 */
class ExtrasRepository(private val db: ExDatabase) {

    private val skillDao = db.skillDao()
    private val notificationDao = db.notificationDao()

    // ---- skills ----

    suspend fun skills(): List<SkillEntity> = skillDao.all()

    suspend fun skillCount(): Int = skillDao.count()

    suspend fun addSkill(skill: SkillEntity): Long = skillDao.insert(skill)

    suspend fun updateSkill(skill: SkillEntity) = skillDao.update(skill)

    suspend fun deleteSkill(id: Long) = skillDao.delete(id)

    suspend fun ensurePreloadedSkills() {
        if (skillDao.count() > 0) return
        val now = System.currentTimeMillis()
        preloads(now).forEach { skillDao.insert(it) }
    }

    fun preloads(now: Long = System.currentTimeMillis()): List<SkillEntity> = listOf(
        SkillEntity(
            name = "Flyer Caption",
            triggerPhrase = "flyer caption",
            prompt = "You help a graphic designer sell flyers. From the text or image the user gives, " +
                "write: 1 catchy caption, 5-10 hashtags, and a WhatsApp broadcast message the designer " +
                "can copy. Short, ready to paste, no lecture.",
            steps = "[]",
            buttonLabel = "Flyer Caption",
            type = "prompt",
            createdAt = now
        ),
        SkillEntity(
            name = "Client Reply",
            triggerPhrase = "client reply",
            prompt = "Draft a polite, firm reply to a design client using the price list in the profile. " +
                "Protect the price, be friendly, end with one clear next step (e.g. send design details + deposit). " +
                "Reply only with the message text.",
            steps = "[]",
            buttonLabel = "Client Reply",
            type = "prompt",
            createdAt = now
        ),
        SkillEntity(
            name = "Design Critique",
            triggerPhrase = "design critique",
            prompt = "Act as a senior designer sitting beside the user. Critique layout, hierarchy, colour, " +
                "font, spacing and contrast. Be specific and practical, in this order: what works, what to fix first, " +
                "quick wins. Short bullets.",
            steps = "[]",
            buttonLabel = "Design Critique",
            type = "prompt",
            createdAt = now
        ),
        SkillEntity(
            name = "Pidgin Translate",
            triggerPhrase = "pidgin translate",
            prompt = "Translate between English and Nigerian Pidgin. If the input is English, reply in natural " +
                "Pidgin. If the input is Pidgin, reply in clean English. Reply with the translation only.",
            steps = "[]",
            buttonLabel = "Pidgin Translate",
            type = "prompt",
            createdAt = now
        ),
        SkillEntity(
            name = "Daily Plan",
            triggerPhrase = "daily plan",
            prompt = "",
            steps = stepsJson(
                listOf(
                    "calendar_today",
                    "summarise_notifications",
                    "ai:Using the calendar and notifications above (if any), make a short practical plan for today in a friendly Nigerian tone: today's must-dos first, then one quick win. Keep it brief."
                )
            ),
            buttonLabel = "Daily Plan",
            type = "workflow",
            createdAt = now
        )
    )

    // ---- notifications (on-device only) ----

    suspend fun storeNotification(
        pkg: String,
        appLabel: String,
        title: String,
        text: String,
        postedAt: Long = System.currentTimeMillis()
    ) {
        if (pkg.isBlank()) return
        notificationDao.insert(
            NotificationEntity(
                pkg = pkg,
                appLabel = appLabel.ifBlank { pkg },
                title = title.trim(),
                text = text.trim(),
                postedAt = postedAt
            )
        )
        notificationDao.trim(MAX_NOTIFICATIONS)
    }

    suspend fun recentNotifications(limit: Int = 50): List<NotificationEntity> =
        notificationDao.recent(limit)

    suspend fun notificationsSince(since: Long, limit: Int = 100): List<NotificationEntity> =
        notificationDao.since(since, limit)

    suspend fun notificationsForPackage(pkg: String, limit: Int = 50): List<NotificationEntity> =
        notificationDao.forPackage(pkg, limit)

    suspend fun clearNotifications() = notificationDao.clear()

    suspend fun deleteNotification(id: Long) = notificationDao.delete(id)

    companion object {
        const val MAX_NOTIFICATIONS = 200

        fun stepsJson(steps: List<String>): String {
            val arr = JSONArray()
            steps.forEach { arr.put(it) }
            return arr.toString()
        }

        fun parseSteps(json: String?): List<String> {
            if (json.isNullOrBlank()) return emptyList()
            return try {
                val arr = JSONArray(json)
                (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
            } catch (e: Exception) {
                json.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
            }
        }

        fun skillToJson(skill: SkillEntity): JSONObject = JSONObject()
            .put("name", skill.name)
            .put("triggerPhrase", skill.triggerPhrase)
            .put("prompt", skill.prompt)
            .put("steps", try { JSONArray(skill.steps) } catch (e: Exception) { JSONArray() })
            .put("buttonLabel", skill.buttonLabel)
            .put("type", skill.type)

        fun skillFromJson(obj: JSONObject, createdAt: Long = System.currentTimeMillis()): SkillEntity {
            val stepsArr = obj.optJSONArray("steps")
            val steps = if (stepsArr != null) {
                (0 until stepsArr.length()).joinToString(",") { stepsArr.optString(it) }
                    .let { joined ->
                        val a = JSONArray()
                        joined.split(",").filter { it.isNotBlank() }.forEach { a.put(it) }
                        a.toString()
                    }
            } else {
                val raw = obj.optString("steps", "")
                if (raw.isBlank()) "[]" else stepsJson(raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() })
            }
            return SkillEntity(
                id = 0,
                name = obj.optString("name", "Skill").ifBlank { "Skill" },
                triggerPhrase = obj.optString("triggerPhrase", obj.optString("trigger", "")),
                prompt = obj.optString("prompt", obj.optString("systemPrompt", "")),
                steps = steps,
                buttonLabel = obj.optString("buttonLabel", obj.optString("name", "Skill")),
                type = obj.optString("type", "prompt").lowercase().ifBlank { "prompt" },
                createdAt = createdAt
            )
        }

        fun skillFromJsonText(text: String): List<SkillEntity>? {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return null
            return try {
                if (trimmed.startsWith("[")) {
                    val arr = JSONArray(trimmed)
                    (0 until arr.length()).mapNotNull { i ->
                        arr.optJSONObject(i)?.let { skillFromJson(it) }
                    }.ifEmpty { null }
                } else {
                    val obj = JSONObject(trimmed.substring(trimmed.indexOf('{'), trimmed.lastIndexOf('}') + 1))
                    listOf(skillFromJson(obj))
                }
            } catch (e: Exception) {
                null
            }
        }
    }
}
