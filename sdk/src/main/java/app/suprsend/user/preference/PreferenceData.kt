package app.suprsend.user.preference

// All models are immutable: every change produces a new copy, so they are safe to diff and share across threads.

data class PreferenceData(
    /** Sections of categories. */
    val sections: List<Section>? = null,
    /** Overall channel preferences. */
    val channelPreferences: List<ChannelPreference>? = null
)

data class Section(
    /** Section name. */
    val name: String? = null,
    /** Section description. */
    val description: String? = null,
    /** Categories in this section. */
    val subcategories: List<Category>? = null
)

data class Category(
    /** Display name. */
    val name: String,
    /** Category slug. */
    val category: String,
    /** Category description. */
    val description: String? = null,
    /** The user's preference for this category. */
    val preference: PreferenceOptions,
    /** Whether the user can change it. */
    val isEditable: Boolean,
    /** Per-channel preferences in this category. */
    val channels: List<CategoryChannel>? = null,
    /**
     * The digest schedules the user can choose for this category (`digest_schedule_options`). The active one has
     * [CategoryDigestSchedule.isUserSelected], else [CategoryDigestSchedule.isDefault]. Null when the category has no digest.
     */
    val digestScheduleOptions: List<CategoryDigestSchedule>? = null,
    /** Custom properties for this category, one entry per property; null when the server sends none. */
    val properties: List<CategoryProperties>? = null
)

data class CategoryChannel(
    /** Channel name. */
    val channel: String,
    /** The user's preference for this channel in the category. */
    val preference: PreferenceOptions,
    /** Whether the user can change it. */
    val isEditable: Boolean
)

data class ChannelPreference(
    /** Channel name. */
    val channel: String,
    /** True when only required notifications are allowed. */
    val isRestricted: Boolean
)

/** Pagination details for a page of categories. */
data class CategoriesMeta(
    val count: Int? = null,
    val limit: Int? = null,
    val offset: Int? = null
)

/** A page of categories. */
data class CategoriesData(
    val meta: CategoriesMeta? = null,
    val results: List<Category>
)

/** A day of the month for a monthly digest. */
data class MonthDay @JvmOverloads constructor(
    /** 1-based position in the month; negative counts from the end. */
    val pos: Int,
    /** Weekdays the position applies to. */
    val day: List<WeekDay>? = null
)

/** A digest schedule field: its default, the user's value (null when not set), and whether it can be changed. */
data class DigestScheduleField<T>(
    val editPolicy: EditPolicy?,
    val defaultValue: T,
    val value: T?
)

/** One digest schedule option of a category; pass its [id] to `updateDigestScheduleInCategory` to choose it. */
data class CategoryDigestSchedule(
    val id: String,
    val label: String,
    val frequency: DigestFrequency,
    /** Repeat interval in [frequency] units; null for [DigestFrequency.INSTANTLY], which has none. */
    val interval: Int?,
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

/** One custom property of a category. */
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

/** Digest schedule fields to update; null fields are left unchanged. */
data class UpdateCategoryDigestSchedulePayload @JvmOverloads constructor(
    val id: String,
    val time: String? = null,
    val dtstart: String? = null,
    val weekdays: List<WeekDay>? = null,
    val monthdays: List<MonthDay>? = null
)

/** A category property value to update, keyed by [CategoryProperties.key]. */
data class UpdateCategoryPropertyPayload(
    val key: String,
    val value: PropertyValue
)

/** Merges a server reply: name, preference and editability come from the reply; omitted fields keep their value. */
internal fun Category.mergedWith(reply: Category): Category = copy(
    name = reply.name,
    preference = reply.preference,
    isEditable = reply.isEditable,
    description = reply.description ?: description,
    channels = reply.channels ?: channels,
    digestScheduleOptions = reply.digestScheduleOptions ?: digestScheduleOptions,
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
