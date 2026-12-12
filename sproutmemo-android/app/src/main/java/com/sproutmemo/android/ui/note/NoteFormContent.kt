package com.sproutmemo.android.ui.note

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.sproutmemo.android.data.local.DraftMediaStore
import com.sproutmemo.android.data.local.StorageDirs
import com.sproutmemo.android.media.AudioRecorder
import com.sproutmemo.android.stt.SproutSttHolder
import com.sproutmemo.android.ui.components.GlassMediaButton
import com.sproutmemo.android.ui.components.ImageEditDialog
import com.sproutmemo.android.ui.components.LocalImeScrollExtraBottomPadding
import com.sproutmemo.android.ui.components.MediaAttachmentPreviewGrid
import com.sproutmemo.android.ui.components.SproutToastController
import com.sproutmemo.android.ui.components.StationeryCard
import com.sproutmemo.android.ui.components.StationeryIcon
import com.sproutmemo.android.ui.components.gridPaper
import com.sproutmemo.android.ui.components.voice.VoiceFormController
import com.sproutmemo.android.ui.components.voice.VoiceIslandOverlay
import com.sproutmemo.android.ui.components.voice.VoiceTargetField
import com.sproutmemo.android.ui.theme.LocalAppColors
import com.sproutmemo.android.ui.theme.SproutTextScale
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteFormContent(
    viewModel: NoteFormViewModel,
    submitButtonText: String,
    onCancel: () -> Unit,
    onSubmitClick: (() -> Unit)? = null,
    draftBannerContent: (@Composable () -> Unit)? = null
) {
    val colors = LocalAppColors.current
    val config = LocalConfiguration.current
    val isTablet = remember(config) { config.screenWidthDp >= 600 }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                viewModel.flushDraftNow()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            viewModel.flushDraftNow()
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val auxiliaryText by viewModel.auxiliaryText.collectAsState()
    val answerText by viewModel.answerText.collectAsState()
    val attachmentRoles by viewModel.attachmentRoles.collectAsState()
    val localMediaItems by viewModel.localMediaItems.collectAsState()

    var editingImageIndex by remember { mutableStateOf<Int?>(null) }
    var showSourceSettings by remember { mutableStateOf(false) }
    var addMediaSheetType by remember { mutableStateOf<String?>(null) }

    val context = LocalContext.current
    val fileProviderAuthority = "com.sproutmemo.android.fileprovider"

    var tempPhotoUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var tempVideoUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var captureType by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCapturedPhotoUriString by rememberSaveable { mutableStateOf<String?>(null) }

    val audioRecorder = remember { AudioRecorder(context) }
    var isRecording by remember { mutableStateOf(false) }

    val sttCoordinator = remember(context) { SproutSttHolder.getCoordinator(context) }
    val sttUiState by sttCoordinator.uiState.collectAsState()
    val isVoiceSttActive by sttCoordinator.isActiveSessionFlow.collectAsState()
    val bodyTarget = remember { VoiceTargetField("body", "正文", "题目正文", isTitleLike = false) }
    val answerTarget = remember { VoiceTargetField("answer", "答案", "答案与解析", isTitleLike = false) }
    val voiceTargets = remember { listOf(bodyTarget, answerTarget) }
    val voiceController = remember { VoiceFormController(bodyTarget) }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris: List<Uri> ->
        uris.forEach { uri -> viewModel.addMediaItem(uri, "image") }
    }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris: List<Uri> ->
        uris.forEach { uri -> viewModel.addMediaItem(uri, "audio") }
    }

    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris: List<Uri> ->
        uris.forEach { uri -> viewModel.addMediaItem(uri, "video") }
    }

    val cameraImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uriStr = tempPhotoUriString
        tempPhotoUriString = null
        if (success && !uriStr.isNullOrBlank()) {
            pendingCapturedPhotoUriString = uriStr
        } else if (!uriStr.isNullOrBlank()) {
            DraftMediaStore.deleteOwnedFileIfExists(context, Uri.parse(uriStr))
        }
    }

    val cameraVideoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CaptureVideo()
    ) { success ->
        val uriStr = tempVideoUriString
        tempVideoUriString = null
        if (success && !uriStr.isNullOrBlank()) {
            viewModel.addMediaItem(Uri.parse(uriStr), "video")
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            val tempFile = audioRecorder.startRecording()
            isRecording = tempFile != null
        } else {
            SproutToastController.warning("请授予录音权限以进行实时录制")
        }
    }

    val launchPhotoCapture = {
        val photoFile = DraftMediaStore.createCaptureFile(context, isVideo = false)
        val uri = FileProvider.getUriForFile(context, fileProviderAuthority, photoFile)
        tempPhotoUriString = uri.toString()
        cameraImageLauncher.launch(uri)
    }

    val launchVideoCapture = {
        val videoFile = DraftMediaStore.createCaptureFile(context, isVideo = true)
        val uri = FileProvider.getUriForFile(context, fileProviderAuthority, videoFile)
        tempVideoUriString = uri.toString()
        cameraVideoLauncher.launch(uri)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val cameraGranted = permissions[Manifest.permission.CAMERA] ?: false
        val audioGranted = permissions[Manifest.permission.RECORD_AUDIO] ?: false
        if (cameraGranted) {
            if (captureType == "photo") {
                launchPhotoCapture()
            } else if (captureType == "video") {
                if (audioGranted) {
                    launchVideoCapture()
                } else {
                    SproutToastController.warning("请授予录音权限以进行实时录像")
                }
            }
        } else {
            SproutToastController.warning("请授予相机权限以进行实时拍摄/录像")
        }
    }

    val onCaptureImage = {
        val permissionCheck = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
        if (permissionCheck == PackageManager.PERMISSION_GRANTED) {
            launchPhotoCapture()
        } else {
            captureType = "photo"
            cameraPermissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
        }
    }

    val onCaptureVideo = {
        val cameraCheck = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
        val audioCheck = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
        if (cameraCheck == PackageManager.PERMISSION_GRANTED && audioCheck == PackageManager.PERMISSION_GRANTED) {
            launchVideoCapture()
        } else {
            captureType = "video"
            cameraPermissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
        }
    }

    val onToggleRecording = {
        if (isRecording) {
            val voiceFile = audioRecorder.stopRecording()
            isRecording = false
            if (voiceFile != null) {
                viewModel.addMediaItem(Uri.fromFile(voiceFile), "audio")
            }
        } else if (isVoiceSttActive) {
            SproutToastController.info("正在进行语音转文字，请先完成或取消")
        } else {
            val permissionCheck = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            )
            if (permissionCheck == PackageManager.PERMISSION_GRANTED) {
                val tempFile = audioRecorder.startRecording()
                isRecording = tempFile != null
            } else {
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    @Composable
    fun NoteInputAndMediaSection() {
        StationeryCard(
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                NoteTextInputsSection(
                    auxiliaryText = auxiliaryText,
                    onAuxiliaryTextChange = { viewModel.auxiliaryText.value = it },
                    answerText = answerText,
                    onAnswerTextChange = { viewModel.answerText.value = it },
                    voiceController = voiceController,
                    isVoiceEnabled = sttUiState.isFeatureEnabled,
                    bodyTarget = bodyTarget,
                    answerTarget = answerTarget
                )

                Spacer(modifier = Modifier.height(16.dp))

                MediaAttachmentPreviewGrid(
                    items = localMediaItems,
                    attachmentRoles = attachmentRoles,
                    isRecording = isRecording,
                    onCycleMediaRole = { viewModel.cycleMediaRole(it) },
                    onRemoveItem = { viewModel.removeMediaItem(it) },
                    onEditImage = { editingImageIndex = it },
                    onRotateImage = { viewModel.rotateMediaBy90(it) },
                    onUpdateMediaName = { idx, name -> viewModel.updateMediaName(idx, name) },
                    onMoveItem = { type, groupIndex, direction ->
                        viewModel.moveMediaItemWithinType(type, groupIndex, direction)
                    },
                    onReorderItem = { type, from, to ->
                        viewModel.reorderMediaItemWithinType(type, from, to)
                    },
                    onAddImageClick = { addMediaSheetType = "image" },
                    onAddVideoClick = { addMediaSheetType = "video" },
                    onAddAudioClick = { addMediaSheetType = "audio" },
                    onToggleRecording = onToggleRecording
                )
            }
        }
    }

    val extraImePadding = if (
        sttUiState.isFeatureEnabled &&
        !showSourceSettings &&
        editingImageIndex == null &&
        pendingCapturedPhotoUriString == null
    ) {
        96.dp
    } else {
        28.dp
    }

    CompositionLocalProvider(LocalImeScrollExtraBottomPadding provides extraImePadding) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .gridPaper(colors.darkBg, colors.rule)
                    .padding(16.dp)
            ) {
                if (isTablet) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        draftBannerContent?.let { banner ->
                            banner()
                            Spacer(modifier = Modifier.height(12.dp))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1.2f)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                NoteInputAndMediaSection()
                                Spacer(modifier = Modifier.height(104.dp))
                            }
                            Column(
                                modifier = Modifier
                                    .weight(0.8f)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                NoteSourceSummaryCard(
                                    viewModel = viewModel,
                                    onOpenSettings = { showSourceSettings = true }
                                )
                                NoteAttributesAndSubmitSection(
                                    viewModel = viewModel,
                                    submitButtonText = submitButtonText,
                                    onCancel = onCancel,
                                    onSubmitClick = onSubmitClick
                                )
                                Spacer(modifier = Modifier.height(104.dp))
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        draftBannerContent?.invoke()
                        NoteSourceSummaryCard(
                            viewModel = viewModel,
                            onOpenSettings = { showSourceSettings = true }
                        )
                        NoteInputAndMediaSection()
                        NoteAttributesAndSubmitSection(
                            viewModel = viewModel,
                            submitButtonText = submitButtonText,
                            onCancel = onCancel,
                            onSubmitClick = onSubmitClick
                        )
                        Spacer(modifier = Modifier.height(104.dp))
                    }
                }
            }

            if (!showSourceSettings && editingImageIndex == null && pendingCapturedPhotoUriString == null) {
                VoiceIslandOverlay(
                    targets = voiceTargets,
                    voiceController = voiceController,
                    sttCoordinator = sttCoordinator,
                    canStartSession = {
                        if (isRecording) "正在录制语音附件，请先停止录音" else null
                    }
                )
            }
        }
    }

    if (showSourceSettings) {
        SourceSettingsBottomSheet(
            viewModel = viewModel,
            onDismiss = { showSourceSettings = false },
            onConfirm = { showSourceSettings = false }
        )
    }

    editingImageIndex?.let { index ->
        if (index in localMediaItems.indices) {
            val mediaItem = localMediaItems[index]
            val editorOutDir = viewModel.getDraftMediaDir() ?: File(StorageDirs.userMediaCacheDir(context), "edited_images")
            val canReset = mediaItem.originalUri != null &&
                (mediaItem.originalUri != mediaItem.uri || mediaItem.rotation % 360f != 0f || mediaItem.isReplacedRemote)
            ImageEditDialog(
                imageUri = mediaItem.uri,
                originalUri = mediaItem.originalUri,
                initialRotation = mediaItem.rotation,
                outputDir = editorOutDir,
                canResetToOriginal = canReset,
                onDismiss = { editingImageIndex = null },
                onConfirm = { editedUri, isReset ->
                    editingImageIndex = null
                    viewModel.applyEditedImage(index, editedUri, isReset)
                }
            )
        }
    }

    pendingCapturedPhotoUriString?.let { capturedUriStr ->
        val capturedUri = Uri.parse(capturedUriStr)
        val editorOutDir = viewModel.getDraftMediaDir() ?: File(StorageDirs.userMediaCacheDir(context), "edited_images")
        ImageEditDialog(
            imageUri = capturedUri,
            originalUri = capturedUri,
            initialRotation = 0f,
            outputDir = editorOutDir,
            canResetToOriginal = false,
            onDismiss = {
                pendingCapturedPhotoUriString = null
                DraftMediaStore.deleteOwnedFileIfExists(context, capturedUri)
            },
            onConfirm = { editedUri, _ ->
                pendingCapturedPhotoUriString = null
                viewModel.addCapturedEditedImage(capturedUri, editedUri)
            }
        )
    }

    addMediaSheetType?.let { mediaType ->
        AddMediaSourceBottomSheet(
            mediaType = mediaType,
            onDismiss = { addMediaSheetType = null },
            onPickImage = { imagePickerLauncher.launch("image/*") },
            onCaptureImage = onCaptureImage,
            onPickVideo = { videoPickerLauncher.launch("video/*") },
            onCaptureVideo = onCaptureVideo,
            onPickAudio = { audioPickerLauncher.launch("audio/*") },
            onToggleRecording = onToggleRecording
        )
    }
}
