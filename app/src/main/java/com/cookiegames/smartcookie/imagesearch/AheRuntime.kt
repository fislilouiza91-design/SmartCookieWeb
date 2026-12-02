package com.cookiegames.smartcookie.imagesearch

/**
 * Runtime representation of the AHE widget tree. The original binary parser
 * creates widgets from numeric IDs and applies typed attributes through
 * setIntAttribute/setLongAttribute/setStringAttribute/setDoubleAttribute/
 * setListAttribute/setMapAttribute.
 */
sealed class AheAttribute {
    data class IntValue(val value: Int) : AheAttribute()
    data class LongValue(val value: Long) : AheAttribute()
    data class StringValue(val value: String) : AheAttribute()
    data class DoubleValue(val value: Double) : AheAttribute()
    data class ListValue(val value: List<AheAttribute>) : AheAttribute()
    data class MapValue(val value: Map<String, AheAttribute>) : AheAttribute()
}

data class AheWidgetRecord(
    val numericId: Long,
    val attributes: Map<Long, AheAttribute>,
    val children: List<AheWidgetRecord> = emptyList(),
    val templateData: Map<String, AheAttribute> = emptyMap(),
    val slotId: String? = null,
    val bindSlot: String? = null
)

sealed class AheWidgetInstance {
    data class Image(val record: AheWidgetRecord) : AheWidgetInstance()
    data class Unresolved(val record: AheWidgetRecord) : AheWidgetInstance()
}

/**
 * The APK's f4/d registry confirms these two numeric IDs as image widgets.
 * No other numeric widget IDs are registered here until they are verified.
 */
class AheWidgetFactoryRegistry {
    private val factories = HashMap<Long, (AheWidgetRecord) -> AheWidgetInstance>()

    init {
        AheWidgetCatalog.imageWidgetIds.forEach { id ->
            factories[id] = { record -> AheWidgetInstance.Image(record) }
        }
    }

    fun register(id: Long, factory: (AheWidgetRecord) -> AheWidgetInstance) {
        factories[id] = factory
    }

    fun create(record: AheWidgetRecord): AheWidgetInstance {
        return factories[record.numericId]?.invoke(record)
            ?: AheWidgetInstance.Unresolved(record)
    }

    fun isRegistered(id: Long): Boolean = factories.containsKey(id)
}

/** Runtime registries mirror the separate widget, data-parser and event-handler maps. */
class AheRuntimeContext {
    val widgetFactories = AheWidgetFactoryRegistry()
    val dataParsers = HashMap<Long, AheDataParser>()
    val eventHandlers = HashMap<Long, AheEventHandler>()
    val additionalNames = HashMap<String, String>()

    fun createTree(record: AheWidgetRecord): AheRuntimeWidget {
        val instance = widgetFactories.create(record)
        val children = record.children.map { createTree(it) }
        return AheRuntimeWidget(instance, record, children)
    }
}

data class AheRuntimeWidget(
    val instance: AheWidgetInstance,
    val source: AheWidgetRecord,
    val children: List<AheRuntimeWidget>
)

interface AheDataParser {
    fun parse(context: AheRuntimeContext, record: AheWidgetRecord): AheAttribute?
}

interface AheEventHandler {
    fun handle(context: AheRuntimeContext, record: AheWidgetRecord, event: String)
}

/**
 * AHE template data has two verified modes:
 * type 0 = constant value; type 1 = expression identifier resolved from the
 * runtime expression registry. Expression execution is injected because the
 * APK-specific expression bytecode/ID table has not yet been reconstructed.
 */
data class AheTemplateDataValue(
    val type: Int,
    val constant: AheAttribute? = null,
    val expressionId: String? = null
) {
    fun resolve(expressionResolver: ((String) -> AheAttribute?)? = null): AheAttribute? {
        return when (type) {
            0 -> constant
            1 -> {
                val id = expressionId ?: return null
                expressionResolver?.invoke(id)
            }
            else -> null
        }
    }
}

/**
 * Resolves the documented JSON path form used by AHE expressions. This helper
 * only traverses JSON data; it does not evaluate the APK's expression language.
 */
object AheJsonPathResolver {
    @JvmStatic
    fun resolve(root: Any?, expression: String): Any? {
        if (expression.isBlank()) return root
        val tokens = expression.split(Regex("[ .\\[\\]]+")).filter { it.isNotEmpty() }
        var current: Any? = root
        for (token in tokens) {
            current = when (current) {
                is org.json.JSONObject -> {
                    if (!current.has(token)) return null
                    current.opt(token)
                }
                is org.json.JSONArray -> {
                    val index = token.toIntOrNull() ?: return null
                    if (index !in 0 until current.length()) return null
                    current.opt(index)
                }
                is Map<*, *> -> current[token]
                is List<*> -> {
                    val index = token.toIntOrNull() ?: return null
                    current.getOrNull(index)
                }
                else -> return null
            }
        }
        return current
    }
}
