package com.alpha.assistant.memory.capture

import android.Manifest
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.alpha.assistant.R
import com.alpha.assistant.capabilities.MAX_PHOTO_BYTES
import com.alpha.assistant.capabilities.PhotoCapture
import com.alpha.assistant.capabilities.PhotoCaptureDialog
import com.alpha.assistant.capabilities.PhotoLens
import com.alpha.assistant.ui.AlphaButton
import com.alpha.assistant.ui.AlphaStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private enum class CameraPhase { Ready, Preview, Encoding, Failed, Closed }

/** The caller takes ownership of the JPEG bytes and removes the dialog after either callback. */
@Composable
internal fun MemoryCameraCaptureDialog(
    onDismiss: () -> Unit,
    onCaptured: (mimeType: String, bytes: ByteArray) -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val deliver by rememberUpdatedState(onCaptured)
    val dismissed by rememberUpdatedState(onDismiss)
    var phase by remember { mutableStateOf(CameraPhase.Ready) }
    var lens by remember { mutableStateOf<PhotoLens?>(null) }
    var checked by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(false) }
    var permitted by remember { mutableStateOf(false) }
    var requestingPermission by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf(R.string.memory_capture_camera_failed) }
    var request by remember { mutableStateOf<PhotoCapture?>(null) }
    var encodingJob by remember { mutableStateOf<Job?>(null) }

    fun dismiss() {
        if (phase == CameraPhase.Closed) return
        phase = CameraPhase.Closed
        encodingJob?.cancel()
        dismissed()
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        requestingPermission = false
        permitted = granted && context.hasCapturePermission(Manifest.permission.CAMERA)
    }
    LaunchedEffect(context) {
        lens = withContext(Dispatchers.IO) {
            val lenses = PhotoLens.present(context).orEmpty()
            PhotoLens.REAR.takeIf { it in lenses } ?: lenses.firstOrNull()
        }
        checked = true
    }
    LifecycleResumeEffect(Unit, lifecycleOwner = owner) {
        permitted = context.hasCapturePermission(Manifest.permission.CAMERA)
        resumed = true
        onPauseOrDispose {
            resumed = false
            if (phase == CameraPhase.Encoding) {
                encodingJob?.cancel()
                phase = CameraPhase.Failed
                notice = R.string.memory_capture_camera_interrupted
            }
        }
    }

    LaunchedEffect(checked, resumed, permitted, phase) {
        val selected = lens
        if (!checked || selected == null || !resumed || !permitted || phase != CameraPhase.Ready) return@LaunchedEffect
        phase = CameraPhase.Preview
        request = PhotoCapture(selected, active = { phase == CameraPhase.Preview && resumed }) { status, photo ->
            if (phase == CameraPhase.Preview) {
                request = null
                when {
                    status == "cancelled" -> dismiss()
                    status == "succeeded" && photo != null -> {
                        phase = CameraPhase.Encoding
                        encodingJob = scope.launch {
                            val jpeg = try {
                                withContext(Dispatchers.IO) {
                                    val output = ByteArrayOutputStream()
                                    check(photo.compress(Bitmap.CompressFormat.JPEG, 90, output))
                                    check(output.size().toLong() in 1..MAX_PHOTO_BYTES)
                                    output.toByteArray()
                                }
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                null
                            }
                            if (phase != CameraPhase.Encoding) return@launch
                            permitted = context.hasCapturePermission(Manifest.permission.CAMERA)
                            if (jpeg == null || !resumed ||
                                !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || !permitted
                            ) {
                                phase = CameraPhase.Failed
                                notice = R.string.memory_capture_camera_failed
                            } else {
                                phase = CameraPhase.Closed
                                deliver("image/jpeg", jpeg)
                            }
                        }
                    }
                    else -> {
                        permitted = context.hasCapturePermission(Manifest.permission.CAMERA)
                        phase = CameraPhase.Failed
                        notice = if (status == "unavailable") R.string.memory_capture_camera_unavailable
                            else R.string.memory_capture_camera_failed
                    }
                }
            }
        }
    }

    val preview = request
    if (preview != null) {
        PhotoCaptureDialog(preview)
    } else if (phase != CameraPhase.Closed) {
        val status = when {
            !checked -> R.string.memory_capture_camera_opening
            lens == null -> R.string.memory_capture_camera_unavailable
            phase == CameraPhase.Encoding -> R.string.memory_capture_camera_finishing
            !permitted -> R.string.memory_capture_camera_permission
            phase == CameraPhase.Failed -> notice
            else -> R.string.memory_capture_camera_opening
        }
        AlertDialog(
            onDismissRequest = ::dismiss,
            title = { Text(stringResource(R.string.memory_capture_camera_title), style = AlphaStyle.heading) },
            text = {
                Text(stringResource(status), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = AlphaStyle.body)
            },
            confirmButton = {
                if (checked && lens != null && !permitted && phase != CameraPhase.Encoding) {
                    AlphaButton(
                        enabled = !requestingPermission,
                        onClick = {
                            if (resumed && !requestingPermission) {
                                phase = CameraPhase.Ready
                                requestingPermission = true
                                permission.launch(Manifest.permission.CAMERA)
                            }
                        },
                    ) { Text(stringResource(R.string.memory_capture_camera_allow)) }
                } else if (phase == CameraPhase.Failed) {
                    AlphaButton(onClick = { phase = CameraPhase.Ready }) {
                        Text(stringResource(R.string.memory_capture_retry))
                    }
                }
            },
            dismissButton = { TextButton(onClick = ::dismiss) { Text(stringResource(R.string.memory_cancel)) } },
        )
    }
}
