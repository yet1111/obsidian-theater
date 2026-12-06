package com.ye.zhijiantheater.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.data.model.ModelOption
import com.ye.zhijiantheater.ui.components.models.GmpFamilyCard
import com.ye.zhijiantheater.ui.components.models.GmpSearchField
import com.ye.zhijiantheater.ui.components.models.gmpBuildFamilies
import com.ye.zhijiantheater.ui.components.models.gmpMatches
import com.ye.zhijiantheater.ui.components.models.gmpSplit
import com.ye.zhijiantheater.ui.components.models.rememberExpandedModelGroup
import com.ye.zhijiantheater.ui.designsystem.glass.GlassEmptyState
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSectionHeader
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

@Composable
fun GroupedModelPickerContent(
    models: List<ModelOption>,
    selectedModelId: String,
    onSelectModel: (ModelOption) -> Unit,
    modifier: Modifier = Modifier,
    horizontalInset: Dp = 16.dp,
    showSearchBar: Boolean = false,
) {
    val p = LocalTheaterPalette.current
    var query by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(showSearchBar) { if (!showSearchBar) query = "" }
    val q = if (showSearchBar) query.trim() else ""
    val families = remember(models) { gmpBuildFamilies(models) }
    val (featured, others) = remember(families) { gmpSplit(families) }
    val familyKeys = remember(featured, others) { (featured + others).map { it.key } }
    val activeKey = remember(families, selectedModelId) {
        families.firstOrNull { family -> family.variants.any { it.option.id == selectedModelId } }?.key
    }
    var expandedFamilyKey by rememberExpandedModelGroup(familyKeys, activeKey)
    val sections = remember(featured, others, q) {
        listOf(true to featured, false to others).map { (recommended, group) ->
            recommended to group.filter { gmpMatches(it, q) }
        }
    }
    Column(modifier.fillMaxWidth()) {
        AnimatedVisibility(visible = showSearchBar) {
            Column(Modifier.padding(horizontal = horizontalInset)) {
                GmpSearchField(query, { if (showSearchBar) query = it }, Modifier.padding(vertical = 6.dp))
                HorizontalDivider(thickness = 0.5.dp, color = p.hairline)
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = PaddingValues(start = horizontalInset, end = horizontalInset, top = 10.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            sections.forEach { (recommended, matches) ->
                if (matches.isNotEmpty()) {
                    item(key = "gmp_header_$recommended") {
                        GlassSectionHeader(if (recommended) "互动小说主力推荐" else "全部可用模型", Modifier.animateItem())
                    }
                    items(matches, key = { "gmp_family_${it.key}" }) { family ->
                        GmpFamilyCard(
                            family = family,
                            selectedModelId = selectedModelId,
                            featured = recommended,
                            expanded = q.isNotEmpty() || expandedFamilyKey == family.key,
                            onToggle = if (q.isNotEmpty()) null else ({
                                expandedFamilyKey = if (expandedFamilyKey == family.key) null else family.key
                            }),
                            onSelectModel = { model ->
                                expandedFamilyKey = family.key
                                onSelectModel(model)
                            },
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
            }
            if (sections.all { it.second.isEmpty() }) {
                item(key = "gmp_empty") {
                    GlassEmptyState(
                        if (q.isEmpty()) "暂无可用模型" else "没有匹配「$q」的模型",
                        "", modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

/** Compatibility export used by the Director Dock and existing JVM tests. */
fun formatCompactModelLabel(raw: String): String =
    com.ye.zhijiantheater.ui.components.models.formatCompactModelLabel(raw)
