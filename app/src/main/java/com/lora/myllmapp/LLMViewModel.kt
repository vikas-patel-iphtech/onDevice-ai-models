package com.lora.myllmapp

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ChatUiState(
    val messages: List<Message> = emptyList(),
    val isGenerating: Boolean = false,
    val error: String? = null,
    val isInitialized: Boolean = false
)

data class Message(
    val text: String,
    val isUser: Boolean,
    val timestamp: Long = System.currentTimeMillis()
)

class LLMViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = LLMRepository(application)

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    /**
     * Initialize base model and optional LoRA model.
     * Sends a system message on success or error.
     */
    fun initialize(baseModel: String, loraFile: String?) {
        viewModelScope.launch {
            try {
                addSystemMessage("Initializing models...")

                repo.initialize(baseModel, loraFile)

                _uiState.value = _uiState.value.copy(
                    isInitialized = true,
                    error = null
                )

                addSystemMessage("Models successfully uploaded and initialized ✅")
            } catch (e: Exception) {
                val errorMsg = "Initialization error: ${e.message}"
                _uiState.value = _uiState.value.copy(
                    error = errorMsg,
                    isInitialized = false
                )
                addSystemMessage(errorMsg)
            }
        }
    }

    /**
     * Add a system message to chat (e.g., status messages)
     */
    fun addSystemMessage(text: String) {
        val message = Message(text = text, isUser = false)
        _uiState.value = _uiState.value.copy(
            messages = _uiState.value.messages + message
        )
    }

    /**
     * Send user message and generate AI response
     */
    fun sendMessage(text: String, isUser: Boolean = true) {
        if (text.isBlank() || (_uiState.value.isGenerating && isUser)) return

        val newMessage = Message(text = text, isUser = isUser)

        if (isUser) {

            // Add user message + AI placeholder
            viewModelScope.launch(Dispatchers.Main) {
                _uiState.value = _uiState.value.copy(
                    messages = _uiState.value.messages + newMessage,
                    isGenerating = true,
                    error = null
                )

                // Add empty AI message
                _uiState.value = _uiState.value.copy(
                    messages = _uiState.value.messages + Message("", isUser = false)
                )
            }

            // STREAMING CALL – Safe now
            repo.generateStreaming(
                prompt = text,

                // 🔵 chunk = streaming data
                onChunk = { chunk ->
                    viewModelScope.launch(Dispatchers.Main) {
                        val list = _uiState.value.messages.toMutableList()
                        val last = list.lastIndex
                        list[last] = list[last].copy(text = list[last].text + chunk)

                        _uiState.value = _uiState.value.copy(messages = list)
                    }
                },

                // 🔵 final chunk
                onDone = {
                    viewModelScope.launch(Dispatchers.Main) {
                        _uiState.value = _uiState.value.copy(isGenerating = false)
                    }
                },

                // 🔴 error callback
                onError = { error ->
                    viewModelScope.launch(Dispatchers.Main) {
                        val msg = "Generation error: ${error.message}"
                        _uiState.value = _uiState.value.copy(
                            error = msg,
                            isGenerating = false
                        )
                        addSystemMessage(msg)
                    }
                }
            )

        } else {
            // System / AI final message
            viewModelScope.launch(Dispatchers.Main) {
                _uiState.value = _uiState.value.copy(
                    messages = _uiState.value.messages + newMessage
                )
            }
        }
    }



    /**
     * Clear current error
     */
    fun clearError() {
        _uiState.value = _uiState.value.copy(error = null)
    }

    override fun onCleared() {
        super.onCleared()
        repo.cleanup()
    }
}
