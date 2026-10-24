package com.munshi_ai.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.munshi_ai.data.repository.MunshiRepository
import com.munshi_ai.slm.SlmEngine
import com.munshi_ai.slm.SlmOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


@Composable
fun AiPromptScreen(repository: MunshiRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val slmEngine = remember { SlmEngine(context) }
//    val slmEngine = remember { SlmEngine.getInstance(context) }

    var userInput by remember { mutableStateOf("") }
    var modelOutput by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("AI Prompt")

        OutlinedTextField(
            value = userInput,
            onValueChange = { userInput = it },
            label = { Text("Enter your prompt") },
            modifier = Modifier.fillMaxWidth(),
            enabled = !isLoading
        )

        Button(
            onClick = {
                val rawInput = userInput

                if (rawInput.isBlank()) {
                    status = "Enter a prompt first."
                    return@Button
                }

                scope.launch {
                    isLoading = true
                    modelOutput = ""
                    status = "Loading model..."

                    println( "Pipeline started. Input length=${rawInput.length}")

                    try {
                        val result = withContext(Dispatchers.IO) {
                            println( "Step 1: Loading model")

                            when (val loadResult = slmEngine.loadModel()) {
                                is SlmOutcome.Success -> {
                                    println(

                                        "Step 2: Model loaded. " +
                                                "Loaded=${slmEngine.isLoaded}, " +
                                                "loadTimeMs=${loadResult.value.loadTimeMs}"
                                    )

                                    println(

                                        "Step 3: Calling generateRaw. " +
                                                "Input length=${rawInput.length}"
                                    )

                                    slmEngine.generateRaw(rawInput).also { generationResult ->
                                        when (generationResult) {
                                            is SlmOutcome.Success -> {
                                                println(

                                                    "Step 4: Generation returned. " +
                                                            "Output length=${generationResult.value.text.length}, " +
                                                            "promptTokens=${generationResult.value.promptTokens}, " +
                                                            "generatedTokens=${generationResult.value.generatedTokens}, " +
                                                            "finishReason=${generationResult.value.finishReason}"
                                                )
                                            }

                                            is SlmOutcome.Failure -> {
                                                println(

                                                    "Step 4: Generation failed: $generationResult"
                                                )
                                            }
                                        }
                                    }
                                }

                                is SlmOutcome.Failure -> {
                                    println( "Step 2: Model loading failed: $loadResult")
                                    loadResult
                                }
                            }
                        }

                        when (result) {
                            is SlmOutcome.Success -> {
                                modelOutput = result.value.text
                                status = "Generation complete"

                                println(
                                    "Step 5: UI updated with model result. " +
                                            "Displayed output length=${modelOutput.length}"
                                )
                            }

                            is SlmOutcome.Failure -> {
                                status = "Model error: $result"
                                println( "Pipeline failed: $result")
                            }
                        }
                    } catch (e: Exception) {
                        status = "Error: ${e.message ?: "Unknown error"}"
                        println( "Unexpected pipeline exception")
                    } finally {
                        isLoading = false
                        println( "Pipeline finished")
                    }
                }
            },
            enabled = !isLoading,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (isLoading) "Running..." else "Run Model")
        }

        if (isLoading) {
            CircularProgressIndicator()
        }

        if (status.isNotBlank()) {
            Text(status)
        }

        OutlinedTextField(
            value = modelOutput,
            onValueChange = {},
            label = { Text("Raw Model Output") },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            readOnly = true
        )
    }
}
