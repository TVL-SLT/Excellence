package com.excellence.assistant.ui

import com.excellence.assistant.memory.SkillEntity

/** Callbacks the five main tabs use to talk to MainActivity. */
interface TabHost {
    fun switchTo(tab: String)
    fun requestAppPermission(permission: String, requestCode: Int)
    fun requestAppPermissions(permissions: Array<String>, requestCode: Int)
    fun openChatLook()
    fun openChatSend(text: String)
    fun openToolsClipboard()
    fun useSkill(skill: SkillEntity)
    fun openMemories()
}
