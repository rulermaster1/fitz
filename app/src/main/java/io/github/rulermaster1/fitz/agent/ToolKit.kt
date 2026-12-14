package io.github.rulermaster1.fitz.agent

import io.github.rulermaster1.fitz.llm.ToolSpec
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

// ------------------------------------------------------------------ JSON-schema DSL

class SchemaBuilder {
    internal val props = LinkedHashMap<String, JsonObject>()
    internal val required = ArrayList<String>()

    private fun add(name: String, req: Boolean, o: JsonObject) {
        props[name] = o
        if (req) required += name
    }

    fun string(name: String, desc: String, required: Boolean = false, enum: List<String>? = null) =
        add(name, required, buildJsonObject {
            put("type", "string"); put("description", desc)
            if (enum != null) putJsonArray("enum") { enum.forEach { add(JsonPrimitive(it)) } }
        })

    fun integer(name: String, desc: String, required: Boolean = false) =
        add(name, required, buildJsonObject { put("type", "integer"); put("description", desc) })

    fun number(name: String, desc: String, required: Boolean = false) =
        add(name, required, buildJsonObject { put("type", "number"); put("description", desc) })

    fun boolean(name: String, desc: String, required: Boolean = false) =
        add(name, required, buildJsonObject { put("type", "boolean"); put("description", desc) })

    fun stringArray(name: String, desc: String, required: Boolean = false) =
        add(name, required, buildJsonObject {
            put("type", "array"); put("description", desc); putJsonObject("items") { put("type", "string") }
        })

    fun intArray(name: String, desc: String, required: Boolean = false) =
        add(name, required, buildJsonObject {
            put("type", "array"); put("description", desc); putJsonObject("items") { put("type", "integer") }
        })

    /** Array of objects built with [item]. */
    fun objectArray(name: String, desc: String, required: Boolean = false, item: SchemaBuilder.() -> Unit) =
        add(name, required, buildJsonObject {
            put("type", "array"); put("description", desc); put("items", SchemaBuilder().apply(item).build())
        })

    fun obj(name: String, desc: String, required: Boolean = false, body: (SchemaBuilder.() -> Unit)? = null) =
        add(name, required, if (body != null) SchemaBuilder().apply(body).build().let { o ->
            JsonObject(o + ("description" to JsonPrimitive(desc)))
        } else buildJsonObject { put("type", "object"); put("description", desc) })

    fun build(): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", JsonObject(props))
        if (required.isNotEmpty()) putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
    }
}

fun toolSpec(name: String, description: String, params: SchemaBuilder.() -> Unit = {}): ToolSpec =
    ToolSpec(name, description, SchemaBuilder().apply(params).build())

// ------------------------------------------------------------------ argument helpers

fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let {
    if (it.isString) it.content else it.content
}?.takeIf { it.isNotEmpty() }

fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.let { it.intOrNull ?: it.doubleOrNull?.toInt() ?: it.content.trim().toIntOrNull() }

fun JsonObject.double(key: String): Double? = (this[key] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.content.trim().toDoubleOrNull() }

fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.let { it.booleanOrNull ?: it.content.trim().lowercase().let { s -> if (s == "true") true else if (s == "false") false else null } }

fun JsonObject.strList(key: String): List<String> = when (val v = this[key]) {
    is JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf { s -> s.isNotBlank() } }
    is JsonPrimitive -> if (v is JsonNull) emptyList() else v.content.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    else -> emptyList()
}

fun JsonObject.objList(key: String): List<JsonObject> = (this[key] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()

fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

fun jsonOf(build: JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject(build)

fun JsonElement?.asText(): String? = when (this) {
    null, is JsonNull -> null
    is JsonPrimitive -> content
    else -> toString()
}

fun List<String>.toJsonArray(): JsonArray = buildJsonArray { forEach { add(JsonPrimitive(it)) } }

/** Clip long strings for tool results. */
fun String.clip(max: Int): String = if (length <= max) this else take(max) + "\n… (${length - max} more chars truncated)"

@Suppress("unused")
private fun JsonElement.primitiveOrNull() = runCatching { jsonPrimitive }.getOrNull()
