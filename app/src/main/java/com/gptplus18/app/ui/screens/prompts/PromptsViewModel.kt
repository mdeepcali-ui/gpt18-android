package com.gptplus18.app.ui.screens.prompts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gptplus18.app.data.models.PromptItem
import com.gptplus18.app.data.repository.PromptsRepository
import com.gptplus18.app.util.Result
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PromptsUiState(
    val isLoading: Boolean = true,
    val items: List<PromptItem> = emptyList(),
    val values: Map<String, String> = emptyMap(),
    val loadingFull: Set<String> = emptySet(),
    val savingKey: String? = null,
    val message: String? = null,
    val error: String? = null,
)

@HiltViewModel
class PromptsViewModel @Inject constructor(
    private val repo: PromptsRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(PromptsUiState())
    val state: StateFlow<PromptsUiState> = _state.asStateFlow()

    init { load() }

    fun load() {
        viewModelScope.launch {
            _state.value = _state.value.copy(isLoading = true, error = null)
            when (val r = repo.listPrompts()) {
                is Result.Success -> {
                    _state.value = _state.value.copy(
                        isLoading = false, items = r.data,
                    )
                }
                is Result.Error -> {
                    _state.value = _state.value.copy(
                        isLoading = false, error = r.message,
                    )
                }
            }
        }
    }

    fun ensureFullLoaded(key: String) {
        if (_state.value.values.containsKey(key) || _state.value.loadingFull.contains(key)) return
        viewModelScope.launch {
            _state.value = _state.value.copy(loadingFull = _state.value.loadingFull + key)
            when (val r = repo.getPrompt(key)) {
                is Result.Success -> {
                    _state.value = _state.value.copy(
                        values = _state.value.values + (key to r.data.currentValue),
                        loadingFull = _state.value.loadingFull - key,
                    )
                }
                is Result.Error -> {
                    _state.value = _state.value.copy(
                        loadingFull = _state.value.loadingFull - key,
                        error = r.message,
                    )
                }
            }
        }
    }

    fun updateLocalValue(key: String, value: String) {
        _state.value = _state.value.copy(values = _state.value.values + (key to value))
    }

    fun save(key: String) {
        val value = _state.value.values[key] ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(savingKey = key, message = null, error = null)
            when (val r = repo.updatePrompt(key, value)) {
                is Result.Success -> {
                    val updated = _state.value.items.map {
                        if (it.key == key) it.copy(isModified = true, length = value.length) else it
                    }
                    _state.value = _state.value.copy(
                        savingKey = null, items = updated, message = "✅ تم الحفظ",
                    )
                }
                is Result.Error -> {
                    _state.value = _state.value.copy(
                        savingKey = null, error = r.message,
                    )
                }
            }
        }
    }

    fun reset(key: String) {
        viewModelScope.launch {
            _state.value = _state.value.copy(savingKey = key, message = null, error = null)
            when (val r = repo.resetPrompt(key)) {
                is Result.Success -> {
                    val updated = _state.value.items.map {
                        if (it.key == key) it.copy(isModified = false, length = r.data.currentValue.length) else it
                    }
                    _state.value = _state.value.copy(
                        savingKey = null, items = updated,
                        values = _state.value.values + (key to r.data.currentValue),
                        message = "↺ تم الاسترجاع",
                    )
                }
                is Result.Error -> {
                    _state.value = _state.value.copy(savingKey = null, error = r.message)
                }
            }
        }
    }

    fun clearMessages() {
        _state.value = _state.value.copy(message = null, error = null)
    }
}
