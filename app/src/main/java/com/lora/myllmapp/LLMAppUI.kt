package com.lora.myllmapp

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LLMAppUI(vm: LLMViewModel = viewModel()) {

    var inputText by remember { mutableStateOf("") }
    val uiState by vm.uiState.collectAsState()
    val listState = rememberLazyListState()
    val context = LocalContext.current

    // URIs for uploaded models
    var baseModelUri by remember { mutableStateOf<Uri?>(null) }
    var loraModelUri by remember { mutableStateOf<Uri?>(null) }

    // Launchers for file picker
    val baseModelLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        baseModelUri = uri
    }

    val loraModelLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        loraModelUri = uri
    }

    // Initialize model once user selects files
    LaunchedEffect(baseModelUri, loraModelUri) {
        baseModelUri?.let { baseUri ->
            try {
                withContext(Dispatchers.IO) {
                    val baseFile = copyUriToFile(context, baseUri, "user_base_model.tflite") { progress ->
                        Log.d("LLMApp", "Copying base model: $progress%")
                    }
                    val loraFile = loraModelUri?.let { loraUri ->
                        copyUriToFile(context, loraUri, "user_lora_model.tflite") { progress ->
                            Log.d("LLMApp", "Copying LoRA model: $progress%")
                        }
                    }

                    // Switch back to Main thread for VM initialization
                    withContext(Dispatchers.Main) {
                        vm.initialize(
                            baseModel = baseFile.absolutePath,
                            loraFile = loraFile?.absolutePath
                        )

                        // Send success message to chat
                        vm.sendMessage("Models successfully uploaded and initialized.", isUser = false)
                    }
                }
            } catch (e: Exception) {
                Log.e("LLMApp", "Error uploading models", e)
                vm.sendMessage("Failed to upload models: ${e.message}", isUser = false)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(top = 30.dp)) {

        // Model upload buttons
        Row(modifier = Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { baseModelLauncher.launch("*/*") }) {
                Text("Select Base Model tflite")
            }
            Button(onClick = { loraModelLauncher.launch("*/*") }) {
                Text("Select LoRA Model tflite")
            }
        }

        baseModelUri?.let { Text("Base model selected: ${it.path}", modifier = Modifier.padding(start = 16.dp)) }
        loraModelUri?.let { Text("LoRA model selected: ${it.path}", modifier = Modifier.padding(start = 16.dp)) }

        Spacer(modifier = Modifier.height(16.dp))

        // Auto-scroll when new messages arrive
        LaunchedEffect(uiState.messages.size) {
            if (uiState.messages.isNotEmpty()) {
                listState.animateScrollToItem(uiState.messages.size - 1)
            }
        }

        // Chat messages
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (uiState.messages.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "Start a conversation...",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            items(uiState.messages) { message ->
                MessageBubble(message = message)
            }

            if (uiState.isGenerating) {
                item { TypingIndicator() }
            }
        }

        // Input area
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shadowElevation = 8.dp,
            tonalElevation = 2.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Type a message...") },
//                    enabled = !uiState.isGenerating && uiState.isInitialized,
                    maxLines = 4,
                    shape = RoundedCornerShape(24.dp)
                )

                FloatingActionButton(
                    onClick = {
                        vm.sendMessage(inputText)
                        inputText = ""
                    }
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send"
                    )
                }
            }
        }
    }
}


// Helper function to copy URI to internal storage
fun copyUriToFile(
    context: Context,
    uri: Uri,
    fileName: String,
    progressCallback: ((Int) -> Unit)? = null
): File {

    val outputFile = File(context.getExternalFilesDir(null), fileName)

    val fileSize = context.contentResolver.query(uri, null, null, null, null)
        ?.use { cursor ->
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            cursor.moveToFirst()
            cursor.getLong(sizeIndex)
        } ?: -1L

    context.contentResolver.openInputStream(uri)?.use { input ->
        outputFile.outputStream().use { output ->
            val buffer = ByteArray(8 * 1024)
            var bytesCopied = 0L
            var read: Int

            while (input.read(buffer).also { read = it } != -1) {
                output.write(buffer, 0, read)
                bytesCopied += read
                if (fileSize > 0) {
                    progressCallback?.invoke((bytesCopied * 100 / fileSize).toInt())
                }
            }
        }
    }

    return outputFile
}


@Composable
fun MessageBubble(message: Message) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (message.isUser)
            Arrangement.End else Arrangement.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (message.isUser) 16.dp else 4.dp,
                bottomEnd = if (message.isUser) 4.dp else 16.dp
            ),
            color = if (message.isUser)
                MaterialTheme.colorScheme.primaryContainer
            else
                MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.widthIn(max = 300.dp)
        ) {
            Text(
                text = message.text,
                modifier = Modifier.padding(12.dp),
                color = if (message.isUser)
                    MaterialTheme.colorScheme.onPrimaryContainer
                else
                    MaterialTheme.colorScheme.onSecondaryContainer,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
fun TypingIndicator() {
    Row(
        modifier = Modifier.padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        repeat(3) { index ->
            var alpha by remember { mutableStateOf(0.3f) }

            LaunchedEffect(Unit) {
                kotlinx.coroutines.delay(300L * index)
                while (true) {
                    alpha = if (alpha == 0.3f) 1f else 0.3f
                    kotlinx.coroutines.delay(600L)
                }
            }

            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(
                        Color.Gray.copy(alpha = alpha),
                        shape = RoundedCornerShape(4.dp)
                    )
            )
        }
    }
}

