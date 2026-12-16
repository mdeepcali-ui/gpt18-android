package com.gptplus18.app.ui.screens.prompts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.*
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.gptplus18.app.data.models.PromptItem
import com.gptplus18.app.ui.theme.*
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromptsScreen(
    onBack: () -> Unit,
    vm: PromptsViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsState()
    val tabs = listOf("chat" to "💬 شات", "media" to "🎨 ميديا", "edit_router" to "✏️ تعديل الصور", "code" to "💻 برمجة", "router" to "🧠 موجّه")
    var currentTab by remember { mutableIntStateOf(0) }

    LaunchedEffect(state.message, state.error) {
        if (state.message != null || state.error != null) {
            delay(2500)
            vm.clearMessages()
        }
    }

    Scaffold(
        containerColor = BgPrimary,
        topBar = {
            TopAppBar(
                title = { Text("إدارة البرومبتات", color = TextPrimary, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, "رجوع", tint = TextPrimary)
                    }
                },
                actions = {
                    IconButton(onClick = { vm.load() }) {
                        Icon(Icons.Default.Refresh, "تحديث", tint = Accent)
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            TabRow(
                selectedTabIndex = currentTab,
                containerColor = BgPrimary,
                contentColor = Accent,
                indicator = { positions ->
                    if (positions.isNotEmpty()) {
                        Box(
                            Modifier
                                .tabIndicatorOffset(positions[currentTab])
                                .height(3.dp)
                                .background(Accent)
                        )
                    }
                }
            ) {
                tabs.forEachIndexed { idx, (_, label) ->
                    Tab(
                        selected = currentTab == idx,
                        onClick = { currentTab = idx },
                        text = { Text(label, color = if (currentTab == idx) Accent else TextPrimary.copy(alpha = 0.6f)) }
                    )
                }
            }

            when {
                state.isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Accent)
                }
                state.error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("❌ ${state.error}", color = Color.Red)
                }
                else -> {
                    val filtered = state.items.filter { it.category == tabs[currentTab].first }
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(filtered, key = { it.key }) { item ->
                            PromptCard(
                                item = item,
                                value = state.values[item.key] ?: "",
                                isLoading = state.loadingFull.contains(item.key),
                                isSaving = state.savingKey == item.key,
                                onLoad = { vm.ensureFullLoaded(item.key) },
                                onChange = { vm.updateLocalValue(item.key, it) },
                                onSave = { vm.save(item.key) },
                                onReset = { vm.reset(item.key) },
                            )
                        }
                    }
                }
            }
        }
    }

    // Toast
    state.message?.let {
        LaunchedEffect(it) {
            kotlinx.coroutines.delay(100)
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Surface(
                Modifier.padding(16.dp),
                color = Color(0xFF1a1a2e),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(it, Modifier.padding(12.dp), color = Color.White)
            }
        }
    }
}

@Composable
private fun PromptCard(
    item: PromptItem,
    value: String,
    isLoading: Boolean,
    isSaving: Boolean,
    onLoad: () -> Unit,
    onChange: (String) -> Unit,
    onSave: () -> Unit,
    onReset: () -> Unit,
) {
    LaunchedEffect(item.key) { onLoad() }

    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF0a0a0f)),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(item.title, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    if (item.description.isNotBlank()) {
                        Text(item.description, color = TextPrimary.copy(alpha = 0.5f), fontSize = 11.sp, lineHeight = 15.sp)
                    }
                }
                Surface(
                    color = if (item.isModified) Color(0x33fb923c) else Color(0x3322c55e),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(
                        if (item.isModified) "✏️ مُعدّل" else "✓ افتراضي",
                        Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        fontSize = 10.sp,
                        color = if (item.isModified) Color(0xFFfb923c) else Color(0xFF4ade80),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            if (isLoading) {
                Box(
                    Modifier.fillMaxWidth().height(180.dp).background(Color(0xFF05050a), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = Accent, modifier = Modifier.size(24.dp))
                }
            } else {
                OutlinedTextField(
                    value = value,
                    onValueChange = onChange,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 400.dp),
                    textStyle = LocalTextStyle.current.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = TextPrimary,
                        lineHeight = 16.sp,
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Accent,
                        unfocusedBorderColor = Color(0xFF22222a),
                        focusedContainerColor = Color(0xFF05050a),
                        unfocusedContainerColor = Color(0xFF05050a),
                    ),
                    shape = RoundedCornerShape(8.dp),
                )
            }

            Spacer(Modifier.height(10.dp))

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onSave,
                    enabled = !isSaving && !isLoading,
                    colors = ButtonDefaults.buttonColors(containerColor = Accent),
                ) {
                    if (isSaving) {
                        CircularProgressIndicator(color = Color.White, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Save, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("حفظ", fontSize = 12.sp)
                    }
                }
                OutlinedButton(
                    onClick = onReset,
                    enabled = !isSaving && item.isModified,
                ) {
                    Text("↺ استرجاع", fontSize = 12.sp, color = Color(0xFFf87171))
                }
                Spacer(Modifier.weight(1f))
                Text("${value.length} حرف", color = TextPrimary.copy(alpha = 0.4f), fontSize = 10.sp)
            }
        }
    }
}
