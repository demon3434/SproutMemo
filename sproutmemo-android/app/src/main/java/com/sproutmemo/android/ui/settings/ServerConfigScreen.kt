package com.sproutmemo.android.ui.settings

import com.sproutmemo.android.ui.components.SproutToastController
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sproutmemo.android.data.local.NoteDraftStore
import com.sproutmemo.android.data.local.UnsyncedDraftSummary
import com.sproutmemo.android.data.remote.ApiClient
import com.sproutmemo.android.data.remote.DualEndpointProbeDecision
import com.sproutmemo.android.data.remote.NetworkProbe
import com.sproutmemo.android.data.remote.NetworkProbeManager
import com.sproutmemo.android.data.remote.NsdHelper
import com.sproutmemo.android.data.remote.normalizeServerUrl
import com.sproutmemo.android.ui.components.ServerEndpointsMismatchDialog
import com.sproutmemo.android.ui.components.ServerFingerprintUnknownDialog
import com.sproutmemo.android.ui.components.ServerSwitchConfirmDialog
import com.sproutmemo.android.ui.components.SproutOutlinedTextField
import com.sproutmemo.android.ui.components.StationeryCard
import com.sproutmemo.android.ui.components.StationeryIcon
import com.sproutmemo.android.ui.components.gridPaper
import com.sproutmemo.android.ui.theme.LocalAppColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class SwitchConfirmState(
    val intraUrl: String,
    val extraUrl: String,
    val decision: DualEndpointProbeDecision.ResolvedServer,
    val draftSummary: UnsyncedDraftSummary
)

private data class UnknownFingerprintState(
    val isUnreachable: Boolean,
    val intraUrl: String,
    val extraUrl: String,
    val preferredUrl: String,
    val draftSummary: UnsyncedDraftSummary
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerConfigScreen(
    onBack: () -> Unit,
    onConfirmServerSwitchReset: (
        intraUrl: String,
        extraUrl: String,
        preferredUrl: String,
        serverId: String?,
        resolvedDecision: DualEndpointProbeDecision.ResolvedServer?
    ) -> Unit = { _, _, _, _, _ -> }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tokenManager = remember { ApiClient.getTokenManager(context) }
    val colors = LocalAppColors.current

    var intranetUrl by remember { mutableStateOf("") }
    var extranetUrl by remember { mutableStateOf("") }
    var testResult by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var isDiscovering by remember { mutableStateOf(false) }

    var mismatchDialogState by remember { mutableStateOf<DualEndpointProbeDecision.MismatchedEndpoints?>(null) }
    var switchConfirmState by remember { mutableStateOf<SwitchConfirmState?>(null) }
    var unknownFingerprintState by remember { mutableStateOf<UnknownFingerprintState?>(null) }

    LaunchedEffect(Unit) {
        tokenManager.ensureInitialized()
        intranetUrl = tokenManager.getIntranetUrlSync()
        extranetUrl = tokenManager.getExtranetUrlSync()
    }

    mismatchDialogState?.let { mismatch ->
        ServerEndpointsMismatchDialog(
            intranetUrl = mismatch.intranetResult.url,
            intranetServerId = mismatch.intranetResult.normalizedServerId,
            extranetUrl = mismatch.extranetResult.url,
            extranetServerId = mismatch.extranetResult.normalizedServerId,
            onDismiss = { mismatchDialogState = null }
        )
    }

    switchConfirmState?.let { pending ->
        ServerSwitchConfirmDialog(
            draftSummary = pending.draftSummary,
            targetUrl = pending.decision.preferredUrl,
            onConfirmSwitch = {
                switchConfirmState = null
                onConfirmServerSwitchReset(
                    pending.intraUrl,
                    pending.extraUrl,
                    pending.decision.preferredUrl,
                    pending.decision.serverId,
                    pending.decision
                )
            },
            onDismiss = { switchConfirmState = null }
        )
    }

    unknownFingerprintState?.let { unknown ->
        ServerFingerprintUnknownDialog(
            isUnreachable = unknown.isUnreachable,
            draftSummary = unknown.draftSummary,
            onSaveKeepSession = {
                unknownFingerprintState = null
                scope.launch {
                    tokenManager.saveServerUrls(unknown.intraUrl, unknown.extraUrl, unknown.preferredUrl)
                    ApiClient.updateBaseUrl(context)
                    NetworkProbeManager.syncStatusFromPreferences(context)
                    SproutToastController.success("配置已保存")
                    onBack()
                }
            },
            onSaveAndResetSession = {
                unknownFingerprintState = null
                onConfirmServerSwitchReset(
                    unknown.intraUrl,
                    unknown.extraUrl,
                    unknown.preferredUrl,
                    null,
                    null
                )
            },
            onDismiss = { unknownFingerprintState = null }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .gridPaper(colors.darkBg, colors.rule)
            .padding(16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)
        ) {
            StationeryIcon(name = "settings", size = 20.dp, tint = colors.neonBlue)
            Text("配置服务地址", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
        }

        StationeryCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "请在此配置知拾服务端的连通地址。保存前将校验内外网实例指纹，防止跨服切换导致数据混淆。",
                    fontSize = 13.sp,
                    color = colors.textSecondary
                )

                Spacer(modifier = Modifier.height(20.dp))

                val textFieldColors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary,
                    focusedLabelColor = colors.neonBlue,
                    unfocusedLabelColor = colors.textSecondary,
                    focusedBorderColor = colors.neonBlue,
                    unfocusedBorderColor = colors.textSecondary.copy(alpha = 0.5f),
                    cursorColor = colors.neonBlue
                )

                SproutOutlinedTextField(
                    value = intranetUrl,
                    onValueChange = { intranetUrl = it },
                    label = { Text("内网服务地址 (LAN URL)") },
                    placeholder = { Text("例如 http://192.168.1.100:8080") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true,
                    colors = textFieldColors
                )

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedButton(
                    onClick = {
                        scope.launch {
                            isDiscovering = true
                            testResult = "正在扫描局域网 SproutMemo 服务 (mDNS)..."
                            try {
                                val found = NsdHelper.discoverServer(context, timeoutMs = 5000)
                                if (!found.isNullOrBlank()) {
                                    intranetUrl = found
                                    testResult = "成功扫描到局域网服务：$found (已填入文本框)"
                                    SproutToastController.success("成功扫描到内网服务并已填入")
                                } else {
                                    testResult = "未在局域网内扫描到 SproutMemo 服务 (mDNS)，请确认手机与服务端处于同一 Wi-Fi 网络"
                                    SproutToastController.warning("未扫描到局域网服务")
                                }
                            } catch (e: Exception) {
                                testResult = "mDNS 扫描异常: ${e.localizedMessage}"
                            } finally {
                                isDiscovering = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(40.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.neonBlue),
                    enabled = !isDiscovering && !testing
                ) {
                    if (isDiscovering) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = colors.neonBlue
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("正在扫描局域网 SproutMemo 服务 (mDNS)...", fontSize = 13.5.sp)
                    } else {
                        StationeryIcon(name = "link", size = 14.dp, tint = colors.neonBlue)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("内网自动发现 (mDNS)", fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                SproutOutlinedTextField(
                    value = extranetUrl,
                    onValueChange = { extranetUrl = it },
                    label = { Text("外网服务地址 (WAN URL)") },
                    placeholder = { Text("例如 https://sproutmemo.com") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true,
                    colors = textFieldColors
                )

                if (testResult.isNotBlank()) {
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = testResult,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            testResult.contains("不一致") || testResult.contains("失败") || testResult.contains("不可达") -> colors.neonRed
                            testResult.contains("成功") -> colors.neonGreen
                            else -> colors.textSecondary
                        }
                    )
                }

                Spacer(modifier = Modifier.height(24.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val cleanIntra = normalizeServerUrl(intranetUrl)
                            val cleanExtra = normalizeServerUrl(extranetUrl)
                            if (cleanIntra.isBlank() && cleanExtra.isBlank()) {
                                testResult = "请输入至少一个服务地址"
                                return@OutlinedButton
                            }
                            testing = true
                            testResult = "正在测试连通性与服务器指纹..."
                            scope.launch {
                                val intraProbe = if (cleanIntra.isNotBlank()) NetworkProbe.probePing(cleanIntra) else null
                                val extraProbe = if (cleanExtra.isNotBlank()) NetworkProbe.probePing(cleanExtra) else null
                                testing = false

                                val lines = buildList {
                                    if (intraProbe != null) {
                                        val fp = intraProbe.normalizedServerId?.take(8)?.let { " #$it" }.orEmpty()
                                        add("内网: " + if (intraProbe.isReachable) "连通成功$fp" else "连通失败")
                                    }
                                    if (extraProbe != null) {
                                        val fp = extraProbe.normalizedServerId?.take(8)?.let { " #$it" }.orEmpty()
                                        add("外网: " + if (extraProbe.isReachable) "连通成功$fp" else "连通失败")
                                    }
                                    if (intraProbe?.isReachable == true && extraProbe?.isReachable == true) {
                                        if (intraProbe.normalizedServerId != extraProbe.normalizedServerId) {
                                            add("警告: 内外网服务器指纹不一致！")
                                        } else if (intraProbe.normalizedServerId != null) {
                                            add("指纹校验: 内外网属于同一服务端实例")
                                        }
                                    }
                                }
                                testResult = lines.joinToString("\n")
                            }
                        },
                        enabled = !testing && !isDiscovering,
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.neonBlue)
                    ) {
                        Text("测试连通性", fontWeight = FontWeight.Bold)
                    }

                    Button(
                        onClick = {
                            val cleanIntra = normalizeServerUrl(intranetUrl)
                            val cleanExtra = normalizeServerUrl(extranetUrl)
                            if (cleanIntra.isBlank() && cleanExtra.isBlank()) {
                                testResult = "请输入至少一个服务地址"
                                return@Button
                            }
                            testing = true
                            testResult = "正在核验服务器实例指纹..."
                            scope.launch {
                                try {
                                    val decision = NetworkProbe.probeDualEndpoints(cleanIntra, cleanExtra)
                                    var currentServerId = tokenManager.getActiveServerIdSync()?.trim()?.takeIf { it.isNotEmpty() }
                                    if (currentServerId == null) {
                                        val oldUrl = normalizeServerUrl(tokenManager.getActiveServerUrlSync())
                                        if (oldUrl.isNotBlank()) {
                                            val oldProbe = NetworkProbe.probePing(oldUrl, 1200L)
                                            oldProbe.normalizedServerId?.takeIf { oldProbe.isReachable }?.let {
                                                currentServerId = it
                                                tokenManager.saveActiveServerId(it)
                                                tokenManager.saveCachedAnchorServerId(it)
                                            }
                                        }
                                    }

                                    when (decision) {
                                        is DualEndpointProbeDecision.MismatchedEndpoints -> {
                                            testResult = "内外网服务器指纹不一致，已拦截保存"
                                            mismatchDialogState = decision
                                        }
                                        is DualEndpointProbeDecision.ResolvedServer -> {
                                            val sameServer = currentServerId == null || currentServerId == decision.serverId
                                            if (sameServer) {
                                                tokenManager.saveServerUrls(cleanIntra, cleanExtra, decision.preferredUrl)
                                                tokenManager.saveActiveServerId(decision.serverId)
                                                tokenManager.saveCachedAnchorServerId(decision.serverId)
                                                NetworkProbeManager.registerVerifiedDecision(decision)
                                                ApiClient.updateBaseUrl(context)
                                                NetworkProbeManager.syncStatusFromPreferences(context)
                                                SproutToastController.success("配置已保存（同服务器无缝切换）")
                                                onBack()
                                            } else {
                                                val draftSummary = withContext(Dispatchers.IO) {
                                                    NoteDraftStore.summarizeAllUnsyncedWork(context)
                                                }
                                                switchConfirmState = SwitchConfirmState(
                                                    intraUrl = cleanIntra,
                                                    extraUrl = cleanExtra,
                                                    decision = decision,
                                                    draftSummary = draftSummary
                                                )
                                            }
                                        }
                                        is DualEndpointProbeDecision.LegacyServerWithoutId,
                                        is DualEndpointProbeDecision.Unreachable -> {
                                            val preferred = (decision as? DualEndpointProbeDecision.LegacyServerWithoutId)?.preferredUrl
                                                ?: cleanIntra.ifBlank { cleanExtra }
                                            val draftSummary = withContext(Dispatchers.IO) {
                                                NoteDraftStore.summarizeAllUnsyncedWork(context)
                                            }
                                            unknownFingerprintState = UnknownFingerprintState(
                                                isUnreachable = decision is DualEndpointProbeDecision.Unreachable,
                                                intraUrl = cleanIntra,
                                                extraUrl = cleanExtra,
                                                preferredUrl = preferred,
                                                draftSummary = draftSummary
                                            )
                                        }
                                    }
                                } finally {
                                    testing = false
                                }
                            }
                        },
                        enabled = !testing && !isDiscovering,
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.neonBlue)
                    ) {
                        Text("保存配置", fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(32.dp))
    }
}
