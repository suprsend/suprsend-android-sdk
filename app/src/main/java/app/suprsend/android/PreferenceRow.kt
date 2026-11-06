package app.suprsend.android

import app.suprsend.user.preference.Category
import app.suprsend.user.preference.ChannelPreference
import app.suprsend.user.preference.PreferenceData

/**
 * One row of the preferences list. Rows hold the SDK's immutable models, so `==` tells DiffUtil exactly which
 * rows changed after an update.
 */
sealed class PreferenceRow(val key: String) {
    object Title : PreferenceRow("title")
    data class SectionHeader(val index: Int, val name: String, val description: String?) : PreferenceRow("section-$index")
    data class CategoryItem(val sectionIndex: Int, val category: Category) : PreferenceRow("category-$sectionIndex-${category.category}")
    data class SectionSpacer(val index: Int) : PreferenceRow("spacer-$index")
    object ChannelHeader : PreferenceRow("channel-header")
    data class ChannelItem(val preference: ChannelPreference, val expanded: Boolean) : PreferenceRow("channel-${preference.channel}")
    object NoChannels : PreferenceRow("no-channels")

    companion object {
        /** Same structure as the Swift PreferenceScreen: title, sections with categories, then channel-level items. */
        fun from(data: PreferenceData, expandedChannels: Set<String>): List<PreferenceRow> {
            val rows = mutableListOf<PreferenceRow>(Title)
            data.sections.orEmpty().forEachIndexed { index, section ->
                section.name?.let { rows += SectionHeader(index, it, section.description) }
                section.subcategories.orEmpty().forEach { rows += CategoryItem(index, it) }
                rows += SectionSpacer(index)
            }
            rows += ChannelHeader
            val channels = data.channelPreferences
            if (channels == null) {
                rows += NoChannels
            } else {
                channels.forEach { rows += ChannelItem(it, it.channel in expandedChannels) }
            }
            return rows
        }
    }
}
