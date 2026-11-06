package app.suprsend.android

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import app.suprsend.android.databinding.ItemChannelPillBinding
import app.suprsend.android.databinding.ItemPrefCategoryBinding
import app.suprsend.android.databinding.ItemPrefChannelBinding
import app.suprsend.android.databinding.ItemPrefChannelHeaderBinding
import app.suprsend.android.databinding.ItemPrefEmptyBinding
import app.suprsend.android.databinding.ItemPrefSectionHeaderBinding
import app.suprsend.android.databinding.ItemPrefSpacerBinding
import app.suprsend.android.databinding.ItemPrefTitleBinding
import app.suprsend.android.databinding.ViewRadioRowBinding
import app.suprsend.user.preference.Category
import app.suprsend.user.preference.CategoryChannel
import app.suprsend.user.preference.ChannelPreference
import app.suprsend.user.preference.PreferenceOptions

class PreferenceAdapter(
    private val onCategoryToggle: (Category, Boolean) -> Unit,
    private val onChannelTap: (Category, CategoryChannel) -> Unit,
    private val onChannelExpand: (ChannelPreference) -> Unit,
    private val onChannelLevelSelect: (ChannelPreference, Boolean) -> Unit
) : ListAdapter<PreferenceRow, RecyclerView.ViewHolder>(DIFF) {

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        PreferenceRow.Title -> TYPE_TITLE
        is PreferenceRow.SectionHeader -> TYPE_SECTION
        is PreferenceRow.CategoryItem -> TYPE_CATEGORY
        is PreferenceRow.SectionSpacer -> TYPE_SPACER
        PreferenceRow.ChannelHeader -> TYPE_CHANNEL_HEADER
        is PreferenceRow.ChannelItem -> TYPE_CHANNEL
        PreferenceRow.NoChannels -> TYPE_EMPTY
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_TITLE -> StaticHolder(ItemPrefTitleBinding.inflate(inflater, parent, false).root)
            TYPE_SECTION -> SectionHolder(ItemPrefSectionHeaderBinding.inflate(inflater, parent, false))
            TYPE_CATEGORY -> CategoryHolder(ItemPrefCategoryBinding.inflate(inflater, parent, false))
            TYPE_SPACER -> StaticHolder(ItemPrefSpacerBinding.inflate(inflater, parent, false).root)
            TYPE_CHANNEL_HEADER -> StaticHolder(ItemPrefChannelHeaderBinding.inflate(inflater, parent, false).root)
            TYPE_CHANNEL -> ChannelHolder(ItemPrefChannelBinding.inflate(inflater, parent, false))
            else -> StaticHolder(ItemPrefEmptyBinding.inflate(inflater, parent, false).root)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is PreferenceRow.SectionHeader -> (holder as SectionHolder).bind(row)
            is PreferenceRow.CategoryItem -> (holder as CategoryHolder).bind(row.category)
            is PreferenceRow.ChannelItem -> (holder as ChannelHolder).bind(row)
            else -> Unit
        }
    }

    private class StaticHolder(view: android.view.View) : RecyclerView.ViewHolder(view)

    private class SectionHolder(private val b: ItemPrefSectionHeaderBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(row: PreferenceRow.SectionHeader) {
            b.sectionName.text = row.name
            b.sectionDescription.text = row.description
            b.sectionDescription.showIf(row.description != null)
        }
    }

    private inner class CategoryHolder(private val b: ItemPrefCategoryBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(category: Category) {
            b.categoryName.text = category.name
            b.categoryDescription.text = category.description
            b.categoryDescription.showIf(category.description != null)

            // Clear the listener first so setting the bound state doesn't fire an update.
            b.categorySwitch.setOnCheckedChangeListener(null)
            b.categorySwitch.isChecked = category.preference == PreferenceOptions.OPT_IN
            b.categorySwitch.isEnabled = category.isEditable
            b.categorySwitch.alpha = if (category.isEditable) 1f else 0.5f
            b.categorySwitch.setOnCheckedChangeListener { _, checked -> onCategoryToggle(category, checked) }

            val channels = category.channels
            b.channelScroll.showIf(channels != null)
            b.channelContainer.removeAllViews()
            channels?.forEach { channel ->
                val pill = ItemChannelPillBinding.inflate(LayoutInflater.from(b.root.context), b.channelContainer, false)
                pill.channelName.text = channel.channel
                pill.channelCircle.background = circle(channel)
                pill.root.alpha = if (channel.isEditable) 1f else 0.6f
                pill.root.isEnabled = channel.isEditable
                pill.root.setOnClickListener { onChannelTap(category, channel) }
                b.channelContainer.addView(pill.root)
            }
        }

        /** Same colours as the Swift ChannelCheckbox. */
        private fun circle(channel: CategoryChannel): GradientDrawable {
            val context = b.root.context
            val selected = channel.preference == PreferenceOptions.OPT_IN
            val fill = when {
                selected && channel.isEditable -> R.color.pref_blue
                selected -> R.color.pref_blue_locked
                channel.isEditable -> R.color.white
                else -> R.color.pref_off_locked
            }
            return GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ContextCompat.getColor(context, fill))
                setStroke(maxOf(1, context.dp(1) / 2), ContextCompat.getColor(context, R.color.pref_circle_stroke))
            }
        }
    }

    private inner class ChannelHolder(private val b: ItemPrefChannelBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(row: PreferenceRow.ChannelItem) {
            val channel = row.preference
            val context = b.root.context
            b.channelName.text = channel.channel
            b.channelStatus.setText(
                if (channel.isRestricted) R.string.preferences_required_only else R.string.preferences_all_notifications
            )
            b.channelHeaderArea.setOnClickListener { onChannelExpand(channel) }

            b.expandedArea.showIf(row.expanded)
            b.expandedTitle.text = context.getString(R.string.preferences_channel_title, channel.channel)
            bindOption(b.optionAll, R.string.preferences_all, R.string.preferences_all_help, !channel.isRestricted) {
                onChannelLevelSelect(channel, false)
            }
            bindOption(b.optionRequired, R.string.preferences_required, R.string.preferences_required_help, channel.isRestricted) {
                onChannelLevelSelect(channel, true)
            }
        }

        private fun bindOption(option: ViewRadioRowBinding, title: Int, help: Int, selected: Boolean, onTap: () -> Unit) {
            option.radioTitle.setText(title)
            option.radioHelp.setText(help)
            option.radioDot.showIf(selected)
            option.root.setOnClickListener { onTap() }
        }
    }

    private companion object {
        const val TYPE_TITLE = 0
        const val TYPE_SECTION = 1
        const val TYPE_CATEGORY = 2
        const val TYPE_SPACER = 3
        const val TYPE_CHANNEL_HEADER = 4
        const val TYPE_CHANNEL = 5
        const val TYPE_EMPTY = 6

        val DIFF = object : DiffUtil.ItemCallback<PreferenceRow>() {
            override fun areItemsTheSame(oldItem: PreferenceRow, newItem: PreferenceRow) = oldItem.key == newItem.key
            override fun areContentsTheSame(oldItem: PreferenceRow, newItem: PreferenceRow) = oldItem == newItem
        }
    }
}
