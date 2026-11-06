package app.suprsend.user.preference

/*
 * Preference models. All of them are immutable: the SDK never edits an object it has handed out.
 * A change produces a new copy (see Preferences), so UI code can compare old and new values
 * (e.g. RecyclerView DiffUtil) and can read them from any thread.
 */

data class PreferenceData(
    /** An array of sections within this preference data (optional) */
    val sections: List<Section>? = null,

    /** An array of channel preferences (optional) */
    val channelPreferences: List<ChannelPreference>? = null
)

data class Section(
    /** The name of the section (optional) */
    val name: String? = null,

    /** A brief description of the section (optional) */
    val description: String? = null,

    /** The categories within this section (optional) */
    val subcategories: List<Category>? = null
)

data class Category(
    /** The name of the category */
    val name: String,

    /** The category slug itself */
    val category: String,

    /** A brief description of the category (optional) */
    val description: String? = null,

    /** The preference for this category */
    val preference: PreferenceOptions,

    /** Whether this category is editable or not */
    val isEditable: Boolean,

    /** The channels of this category (optional) */
    val channels: List<CategoryChannel>? = null,

    /** Digest schedule configured for this category (optional) */
    val digestSchedule: CategoryDigestSchedule? = null,

    /** Custom property configured for this category (optional) */
    val properties: CategoryProperties? = null
)

data class CategoryChannel(
    /** The name of the channel */
    val channel: String,

    /** The preference for this channel in the category */
    val preference: PreferenceOptions,

    /** Whether this channel is editable or not */
    val isEditable: Boolean
)

data class ChannelPreference(
    /** The name of the channel */
    val channel: String,

    /** Whether this channel is restricted (only required notifications) or not */
    val isRestricted: Boolean
)

/** Pagination details returned with a page of categories. */
data class CategoriesMeta(
    val count: Int? = null,
    val limit: Int? = null,
    val offset: Int? = null
)

/** A page of preference categories. */
data class CategoriesData(
    val meta: CategoriesMeta? = null,
    val results: List<Category>
)

data class MonthDay @JvmOverloads constructor(
    /** 1-based position in the month; negative counts from the end */
    val pos: Int,

    /** Weekdays the position applies to (optional) */
    val day: List<WeekDay>? = null
)

/** One editable field of a digest schedule: its default, the user's value, and whether it can be changed. */
data class DigestScheduleField<T>(
    val editPolicy: EditPolicy?,
    val defaultValue: T,
    val value: T?
)

data class CategoryDigestSchedule(
    val id: String,
    val label: String,
    val frequency: DigestFrequency,
    val interval: Int,
    val weekdays: DigestScheduleField<List<WeekDay>>?,
    val monthdays: DigestScheduleField<List<MonthDay>>?,
    val time: DigestScheduleField<String>?,
    val dtstart: DigestScheduleField<String>?,
    val isDefault: Boolean,
    val isUserSelected: Boolean
)

/** A category property value: a string, a number, or a list of strings. */
sealed class PropertyValue {
    data class StringValue(val value: String) : PropertyValue()
    data class NumberValue(val value: Double) : PropertyValue()
    data class ListValue(val value: List<String>) : PropertyValue()

    companion object {
        @JvmStatic
        fun of(value: String): PropertyValue = StringValue(value)

        @JvmStatic
        fun of(value: Double): PropertyValue = NumberValue(value)

        @JvmStatic
        fun of(value: List<String>): PropertyValue = ListValue(value)
    }
}

data class ChoiceItem(
    val label: String,
    val value: PropertyValue
)

data class CategoryProperties(
    val key: String,
    val value: PropertyValue?,
    val label: String,
    val editPolicy: EditPolicy,
    val isOptional: Boolean,
    val isOverridden: Boolean,
    val valueType: PropertyValueType,
    val dynamicChoicesKey: String?,
    val defaultValue: PropertyValue,
    val choices: List<ChoiceItem>?
)

/** Digest schedule fields to apply to a category. Omitted (null) fields are left unchanged. */
data class UpdateCategoryDigestSchedulePayload @JvmOverloads constructor(
    val id: String,
    val time: String? = null,
    val dtstart: String? = null,
    val weekdays: List<WeekDay>? = null,
    val monthdays: List<MonthDay>? = null
)

/** A category property value to apply, keyed by [CategoryProperties.key]. */
data class UpdateCategoryPropertyPayload(
    val key: String,
    val value: PropertyValue
)

/**
 * Merges a server reply into the local category. Like the web SDK's `Object.assign`: name,
 * preference and editability always come from the reply; a field the reply omits keeps its
 * current value. Returns a new object; neither input is changed.
 */
internal fun Category.mergedWith(reply: Category): Category = copy(
    name = reply.name,
    preference = reply.preference,
    isEditable = reply.isEditable,
    description = reply.description ?: description,
    channels = reply.channels ?: channels,
    digestSchedule = reply.digestSchedule ?: digestSchedule,
    properties = reply.properties ?: properties
)

internal fun PreferenceData.findCategory(slug: String): Category? =
    sections.orEmpty().asSequence()
        .flatMap { it.subcategories.orEmpty().asSequence() }
        .firstOrNull { it.category == slug }

/** Returns a copy with every category matching [slug] replaced by [change]; untouched objects are reused. */
internal fun PreferenceData.replaceCategory(slug: String, change: (Category) -> Category): PreferenceData = copy(
    sections = sections?.map { section ->
        val subcategories = section.subcategories
        if (subcategories == null || subcategories.none { it.category == slug }) {
            section
        } else {
            section.copy(subcategories = subcategories.map { if (it.category == slug) change(it) else it })
        }
    }
)
