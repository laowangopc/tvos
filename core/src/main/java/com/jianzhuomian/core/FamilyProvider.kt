package com.jianzhuomian.core

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle

/** 跨应用同步入口，只接受同签名应用（持有 com.jianzhuomian.permission.FAMILY）的调用。 */
class FamilyProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        if (ctx.checkCallingPermission(Family.PERM) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("需要 ${Family.PERM}")
        }
        Family.init(ctx)
        return when (method) {
            "dump" -> Family.dump()
            "merge" -> {
                extras?.let { Family.merge(it) }
                null
            }
            else -> Family.handlers[method]?.invoke(extras)
        }
    }

    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}
