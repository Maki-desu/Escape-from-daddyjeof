package com.example.multiplayer

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import org.json.JSONObject

enum class OperationType {
    CREATE,
    UPDATE,
    DELETE,
    LIST,
    GET,
    WRITE,
}

fun handleFirestoreError(
    error: Throwable,
    operationType: OperationType,
    path: String?,
): Throwable {
    val user = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()
    val payload = runCatching {
        JSONObject().apply {
            put("error", error.message ?: error.javaClass.simpleName)
            put("operationType", operationType.name)
            put("path", path ?: "")
            put("uid", user?.uid ?: "")
            put("email", user?.email ?: "")
        }.toString()
    }.getOrDefault(error.message ?: "Firestore error")
    Log.e("FirestoreError", payload)
    return error
}
