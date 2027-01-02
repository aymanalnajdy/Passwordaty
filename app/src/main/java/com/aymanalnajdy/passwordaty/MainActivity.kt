package com.aymanalnajdy.passwordaty

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

enum class Screen { GATE, SETUP, FORGOT, RESET_PW, LIST, EDIT, SETTINGS, CHANGE_PW, BACKUP, RESTORE }

private const val SUB_UNCATEGORIZED = "__uncategorized__"

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PasswordatyApp(activity = this)
        }
    }
}

@Composable
fun PasswordatyApp(activity: FragmentActivity) {
    val context = LocalContext.current
    val store = remember { VaultStore(context) }
    val scope = rememberCoroutineScope()
    val clipHandler = remember { Handler(Looper.getMainLooper()) }

    var themeName by remember { mutableStateOf(store.themeName) }
    val palette = resolvePalette(themeName)

    var screen by remember { mutableStateOf(if (store.hasVault()) Screen.GATE else Screen.SETUP) }
    var rawKey by remember { mutableStateOf<ByteArray?>(null) }
    var meta by remember { mutableStateOf<VaultMeta?>(null) }
    var items by remember { mutableStateOf<List<VaultItem>>(emptyList()) }
    var accountCategories by remember { mutableStateOf(store.accountCategories) }
    var selectedCat by remember { mutableStateOf<ItemCategory?>(null) } // null = All
    var selectedSubFilter by remember { mutableStateOf<String?>(null) } // category or bank name
    var editIndex by remember { mutableStateOf(-1) }
    var lastActivity by remember { mutableStateOf(System.currentTimeMillis()) }
    var statusMsg by remember { mutableStateOf("") }
    var showThemes by remember { mutableStateOf(false) }
    var bioEnabled by remember { mutableStateOf(store.biometricEnabled) }

    fun touch() { lastActivity = System.currentTimeMillis() }

    fun mergeCategoriesFromItems(loaded: List<VaultItem>) {
        val found = loaded.filter { it.k == ItemCategory.LOGIN && it.c.isNotBlank() }.map { it.c }
        if (found.isNotEmpty()) {
            store.mergeAccountCategories(found)
            accountCategories = store.accountCategories
        }
    }

    fun lock() {
        rawKey = null
        meta = null
        items = emptyList()
        selectedSubFilter = null
        showThemes = false
        screen = if (store.hasVault()) Screen.GATE else Screen.SETUP
    }

    // Inactivity auto-lock check (does NOT lock on app switch)
    LaunchedEffect(rawKey) {
        while (rawKey != null) {
            delay(5000L)
            val ms = store.autoLockMs
            if (ms > 0L && System.currentTimeMillis() - lastActivity > ms) {
                lock()
                break
            }
        }
    }

    fun copySecret(text: String, label: String, onDone: (String) -> Unit = { statusMsg = it }) {
        touch()
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        val clear = store.autoClearClipboard
        onDone("$label copied" + if (clear) " (clears in 30s)." else ".")
        clipHandler.removeCallbacksAndMessages(null)
        if (clear) {
            clipHandler.postDelayed({
                runCatching {
                    val cur = cm.primaryClip?.getItemAt(0)?.text?.toString()
                    if (cur == text) cm.setPrimaryClip(ClipData.newPlainText("", ""))
                }
            }, 30_000L)
        }
    }

    fun persist(next: List<VaultItem>, nextMeta: VaultMeta? = meta, onSuccess: () -> Unit = {}) {
        val k = rawKey ?: return
        val m = nextMeta ?: return
        scope.launch {
            withContext(Dispatchers.IO) {
                store.writeVaultRaw(CryptoEngine.sealVault(k, m, next))
            }
            items = next
            meta = m
            touch()
            onSuccess()
        }
    }

    fun canUseBiometric(): Boolean {
        val bm = BiometricManager.from(context)
        return bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun promptBiometric(onSuccess: () -> Unit, onError: (String) -> Unit) {
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(activity, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onSuccess()
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (errorCode != BiometricPrompt.ERROR_USER_CANCELED && errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON) {
                    onError(errString.toString())
                }
            }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Passwordaty")
            .setSubtitle("Use fingerprint or face to unlock your vault")
            .setNegativeButtonText("Use master password")
            .build()
        prompt.authenticate(info)
    }

    MaterialTheme(colorScheme = palette.toColorScheme()) {
        Surface(modifier = Modifier.fillMaxSize(), color = palette.bg) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding(),
                contentAlignment = Alignment.TopCenter
            ) {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val isWide = maxWidth >= 600.dp
                    val containerMaxWidth = if (isWide) 900.dp else 480.dp

                    Column(
                        modifier = Modifier
                            .widthIn(max = containerMaxWidth)
                            .fillMaxSize()
                            .align(Alignment.TopCenter)
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        when (screen) {
                            Screen.SETUP -> SetupScreen(
                                palette = palette,
                                onCopy = { text, lbl -> copySecret(text, lbl) },
                                onRestore = { screen = Screen.RESTORE },
                                onCreate = { pw, rk, hint, onErr ->
                                    scope.launch {
                                        val (json, opened) = withContext(Dispatchers.IO) {
                                            CryptoEngine.createVaultJson(pw, rk, hint)
                                        }
                                        store.writeVaultRaw(json)
                                        rawKey = opened.rawKey
                                        meta = opened.meta
                                        items = opened.items
                                        touch()
                                        screen = Screen.LIST
                                    }
                                }
                            )

                            Screen.GATE -> GateScreen(
                                hint = store.getHint(),
                                hasRecovery = store.hasRecovery(),
                                showBio = store.biometricEnabled && canUseBiometric(),
                                onBiometric = { onErr ->
                                    promptBiometric(
                                        onSuccess = {
                                            scope.launch {
                                                val res = withContext(Dispatchers.IO) {
                                                    val raw = store.loadBiometricKey() ?: return@withContext null
                                                    val json = store.readVaultRaw() ?: return@withContext null
                                                    runCatching { CryptoEngine.openVaultWithRawKey(json, raw) }.getOrNull()
                                                }
                                                if (res != null) {
                                                    rawKey = res.rawKey
                                                    meta = res.meta
                                                    items = res.items
                                                    mergeCategoriesFromItems(res.items)
                                                    touch()
                                                    screen = Screen.LIST
                                                } else {
                                                    onErr("Biometric key expired. Please unlock with your master password.")
                                                }
                                            }
                                        },
                                        onError = onErr
                                    )
                                },
                                onUnlock = { pw, onErr ->
                                    scope.launch {
                                        val json = store.readVaultRaw()
                                        if (json == null) {
                                            screen = Screen.SETUP
                                            return@launch
                                        }
                                        val res = withContext(Dispatchers.IO) {
                                            runCatching { CryptoEngine.openVault(json, pw, false) }.getOrNull()
                                        }
                                        if (res != null) {
                                            rawKey = res.rawKey
                                            meta = res.meta
                                            items = res.items
                                            mergeCategoriesFromItems(res.items)
                                            touch()
                                            screen = Screen.LIST
                                        } else {
                                            onErr("Wrong password, or the saved vault is damaged.")
                                        }
                                    }
                                },
                                onForgot = { screen = Screen.FORGOT },
                                onRestore = { screen = Screen.RESTORE },
                                onErase = {
                                    store.eraseAll()
                                    lock()
                                }
                            )

                            Screen.FORGOT -> ForgotScreen(
                                onBack = { screen = Screen.GATE },
                                onVerify = { rk, onErr ->
                                    scope.launch {
                                        val json = store.readVaultRaw() ?: return@launch
                                        val res = withContext(Dispatchers.IO) {
                                            runCatching { CryptoEngine.openVault(json, rk, true) }.getOrNull()
                                        }
                                        if (res != null) {
                                            rawKey = res.rawKey
                                            meta = res.meta
                                            items = res.items
                                            mergeCategoriesFromItems(res.items)
                                            touch()
                                            screen = Screen.RESET_PW
                                        } else {
                                            onErr("That recovery key does not match.")
                                        }
                                    }
                                }
                            )

                            Screen.RESET_PW -> ChangePasswordScreen(
                                title = "New master password",
                                initialHint = meta?.hint ?: "",
                                onCancel = { lock() },
                                onSave = { newPw, newHint, onErr ->
                                    val k = rawKey ?: return@ChangePasswordScreen
                                    val m = meta ?: return@ChangePasswordScreen
                                    scope.launch {
                                        val newMeta = withContext(Dispatchers.IO) {
                                            m.copy(wp = CryptoEngine.wrapKey(newPw, k), hint = newHint)
                                        }
                                        persist(items, newMeta) {
                                            statusMsg = "Master password reset."
                                            screen = Screen.LIST
                                        }
                                    }
                                }
                            )

                            Screen.LIST -> ListScreen(
                                palette = palette,
                                isWide = isWide,
                                items = items,
                                accountCategories = accountCategories,
                                selectedCat = selectedCat,
                                selectedSubFilter = selectedSubFilter,
                                statusMsg = statusMsg,
                                showThemes = showThemes,
                                currentTheme = themeName,
                                onToggleThemes = { showThemes = !showThemes; touch() },
                                onSelectTheme = { t ->
                                    themeName = t
                                    store.themeName = t
                                    showThemes = false
                                    touch()
                                },
                                onSelectCat = {
                                    selectedCat = it
                                    selectedSubFilter = null
                                    touch()
                                },
                                onSelectSubFilter = { selectedSubFilter = it; touch() },
                                onSettings = { statusMsg = ""; screen = Screen.SETTINGS; touch() },
                                onLock = { lock() },
                                onAdd = { editIndex = -1; statusMsg = ""; screen = Screen.EDIT; touch() },
                                onEdit = { idx -> editIndex = idx; statusMsg = ""; screen = Screen.EDIT; touch() },
                                onBackup = { statusMsg = ""; screen = Screen.BACKUP; touch() },
                                onRestore = { statusMsg = ""; screen = Screen.RESTORE; touch() },
                                onCopy = { text, lbl -> copySecret(text, lbl) }
                            )

                            Screen.EDIT -> EditScreen(
                                existing = if (editIndex in items.indices) items[editIndex] else null,
                                initialCategory = selectedCat ?: ItemCategory.LOGIN,
                                defaultHolderName = store.defaultHolderName,
                                accountCategories = accountCategories,
                                existingBanks = items
                                    .filter { it.k == ItemCategory.CARD || it.k == ItemCategory.BANK }
                                    .mapNotNull { (it.b.ifBlank { if (it.k == ItemCategory.BANK) it.n else "" }).trim().ifBlank { null } }
                                    .distinctBy { it.lowercase() }
                                    .sorted(),
                                onCopy = { text, lbl, cb -> copySecret(text, lbl, cb) },
                                onCancel = { touch(); screen = Screen.LIST },
                                onSave = { item ->
                                    val next = items.toMutableList()
                                    if (editIndex in items.indices) next[editIndex] = item else next.add(item)
                                    if (item.k == ItemCategory.LOGIN && item.c.isNotBlank()) {
                                        store.mergeAccountCategories(listOf(item.c))
                                        accountCategories = store.accountCategories
                                    }
                                    persist(next) { screen = Screen.LIST }
                                },
                                onDelete = if (editIndex in items.indices) {
                                    {
                                        val next = items.filterIndexed { i, _ -> i != editIndex }
                                        persist(next) { screen = Screen.LIST }
                                    }
                                } else null
                            )

                            Screen.SETTINGS -> {
                                val categoryCounts = remember(items) {
                                    items
                                        .filter { it.k == ItemCategory.LOGIN && it.c.isNotBlank() }
                                        .groupingBy { it.c.trim().lowercase() }
                                        .eachCount()
                                }
                                SettingsScreen(
                                    store = store,
                                    notice = statusMsg,
                                    canUseBio = canUseBiometric(),
                                    bioEnabled = bioEnabled,
                                    accountCategories = accountCategories,
                                    categoryCounts = categoryCounts,
                                    onAddCategory = { raw ->
                                        val added = store.addAccountCategory(raw)
                                        if (added != null) {
                                            accountCategories = store.accountCategories
                                            statusMsg = "Category \"$added\" added."
                                            touch()
                                            true
                                        } else {
                                            false
                                        }
                                    },
                                    onRemoveCategory = { catName ->
                                        store.removeAccountCategory(catName)
                                        accountCategories = store.accountCategories
                                        if (selectedSubFilter.equals(catName, ignoreCase = true)) {
                                            selectedSubFilter = null
                                        }
                                        val affected = items.count {
                                            it.k == ItemCategory.LOGIN && it.c.equals(catName, ignoreCase = true)
                                        }
                                        if (affected > 0) {
                                            val updated = items.map {
                                                if (it.k == ItemCategory.LOGIN && it.c.equals(catName, ignoreCase = true)) {
                                                    it.copy(c = "")
                                                } else {
                                                    it
                                                }
                                            }
                                            persist(updated) {
                                                statusMsg = "Removed \"$catName\" ($affected account${if (affected == 1) "" else "s"} moved to Uncategorized)."
                                            }
                                        } else {
                                            touch()
                                            statusMsg = "Removed \"$catName\"."
                                        }
                                    },
                                    onBack = { statusMsg = ""; touch(); screen = Screen.LIST },
                                    onToggleBio = { enable ->
                                        if (enable) {
                                            val k = rawKey ?: return@SettingsScreen
                                            promptBiometric(
                                                onSuccess = {
                                                    store.saveBiometricKey(k)
                                                    bioEnabled = true
                                                    statusMsg = "Biometric unlock enabled."
                                                },
                                                onError = { statusMsg = it }
                                            )
                                        } else {
                                            store.clearBiometricKey()
                                            bioEnabled = false
                                            statusMsg = "Biometric unlock disabled."
                                        }
                                    },
                                    onChangePassword = { statusMsg = ""; touch(); screen = Screen.CHANGE_PW }
                                )
                            }

                            Screen.CHANGE_PW -> ChangePasswordScreen(
                                title = "Change master password",
                                initialHint = meta?.hint ?: "",
                                onCancel = { touch(); screen = Screen.SETTINGS },
                                onSave = { newPw, newHint, onErr ->
                                    val k = rawKey ?: return@ChangePasswordScreen
                                    val m = meta ?: return@ChangePasswordScreen
                                    scope.launch {
                                        val newMeta = withContext(Dispatchers.IO) {
                                            m.copy(wp = CryptoEngine.wrapKey(newPw, k), hint = newHint)
                                        }
                                        persist(items, newMeta) {
                                            statusMsg = "Master password updated."
                                            screen = Screen.SETTINGS
                                        }
                                    }
                                }
                            )

                            Screen.BACKUP -> BackupScreen(
                                rawJson = store.readVaultRaw() ?: "",
                                onBack = { touch(); screen = Screen.LIST },
                                onCopy = { text, lbl, cb -> copySecret(text, lbl, cb) }
                            )

                            Screen.RESTORE -> RestoreScreen(
                                hasExisting = store.hasVault(),
                                onCancel = { screen = if (rawKey != null) Screen.LIST else Screen.GATE },
                                onRestore = { json, secret, onErr ->
                                    scope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            runCatching { CryptoEngine.openVault(json, secret, false) to false }
                                                .getOrElse {
                                                    runCatching { CryptoEngine.openVault(json, secret, true) to true }.getOrNull()
                                                }
                                        }
                                        if (res != null) {
                                            store.writeVaultRaw(json)
                                            if (store.biometricEnabled) store.saveBiometricKey(res.first.rawKey)
                                            rawKey = res.first.rawKey
                                            meta = res.first.meta
                                            items = res.first.items
                                            mergeCategoriesFromItems(res.first.items)
                                            selectedSubFilter = null
                                            touch()
                                            screen = if (res.second) Screen.RESET_PW else Screen.LIST
                                        } else {
                                            onErr("Could not restore. Check the password or recovery key and the backup.")
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupScreen(
    palette: VaultPalette,
    onCopy: (String, String) -> Unit,
    onRestore: () -> Unit,
    onCreate: (String, String, String, (String) -> Unit) -> Unit
) {
    val rk = remember { CryptoEngine.newRecoveryKey() }
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var hint by remember { mutableStateOf("") }
    var savedRk by remember { mutableStateOf(false) }
    var copiedText by remember { mutableStateOf("Copy recovery key") }
    var err by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        Text("Passwordaty", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text("Create a master password (8 characters or more).", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(value = pw, onValueChange = { pw = it }, label = { Text("Master password") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = pw2, onValueChange = { pw2 = it }, label = { Text("Repeat master password") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = hint, onValueChange = { if (it.length <= 80) hint = it }, label = { Text("Password hint (shown at lock screen)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        Text("Recovery key — write it down and keep it away from this phone:", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        Card(modifier = Modifier.fillMaxWidth(), border = BorderStroke(1.dp, palette.line)) {
            Column(Modifier.padding(12.dp)) {
                Text(rk, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { onCopy(rk, "Recovery key"); copiedText = "Copied" }) {
                    Text(copiedText)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { savedRk = !savedRk }) {
            Checkbox(checked = savedRk, onCheckedChange = { savedRk = it })
            Text("I saved the recovery key")
        }
        if (err.isNotEmpty()) Text(err, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 4.dp))
        Spacer(Modifier.height(8.dp))
        Button(
            enabled = !busy,
            onClick = {
                when {
                    pw.length < 8 -> err = "Use at least 8 characters."
                    pw != pw2 -> err = "The two passwords do not match."
                    hint.isNotBlank() && hint.lowercase().contains(pw.lowercase()) -> err = "The hint must not contain the password."
                    !savedRk -> err = "Save the recovery key, then tick the box."
                    else -> {
                        err = ""
                        busy = true
                        onCreate(pw, rk, hint.trim()) { busy = false; err = it }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (busy) "Creating vault..." else "Create vault")
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onRestore, modifier = Modifier.fillMaxWidth()) { Text("Restore from backup") }
    }
}

@Composable
private fun GateScreen(
    hint: String,
    hasRecovery: Boolean,
    showBio: Boolean,
    onBiometric: ((String) -> Unit) -> Unit,
    onUnlock: (String, (String) -> Unit) -> Unit,
    onForgot: () -> Unit,
    onRestore: () -> Unit,
    onErase: () -> Unit
) {
    var pw by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var armedErase by remember { mutableStateOf(false) }

    LaunchedEffect(showBio) {
        if (showBio) onBiometric { err = it }
    }

    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        Text("Passwordaty", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text("Enter your master password to unlock.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (hint.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text("Hint: $hint", fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = pw,
            onValueChange = { pw = it },
            label = { Text("Master password") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (err.isNotEmpty()) Text(err, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 4.dp))
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                enabled = !busy && pw.isNotEmpty(),
                onClick = {
                    busy = true; err = ""
                    onUnlock(pw) { busy = false; err = it }
                },
                modifier = Modifier.weight(1f)
            ) {
                Text(if (busy) "Unlocking..." else "Unlock")
            }
            if (showBio) {
                OutlinedButton(onClick = { onBiometric { err = it } }) {
                    Icon(Icons.Default.Fingerprint, contentDescription = "Fingerprint unlock")
                }
            }
        }
        if (hasRecovery) {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onForgot) { Text("Forgot password?") }
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onRestore) { Text("Restore from backup") }
            TextButton(onClick = {
                if (armedErase) onErase() else armedErase = true
            }) {
                Text(if (armedErase) "Tap again to erase" else "Erase vault", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun ForgotScreen(onBack: () -> Unit, onVerify: (String, (String) -> Unit) -> Unit) {
    var rk by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    Column {
        Text("Forgot password", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(value = rk, onValueChange = { rk = it }, label = { Text("Recovery key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (err.isNotEmpty()) Text(err, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 4.dp))
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onVerify(rk) { err = it } }) { Text("Continue") }
            OutlinedButton(onClick = onBack) { Text("Back") }
        }
    }
}

@Composable
private fun ChangePasswordScreen(
    title: String,
    initialHint: String,
    onCancel: () -> Unit,
    onSave: (String, String, (String) -> Unit) -> Unit
) {
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var hint by remember { mutableStateOf(initialHint) }
    var err by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = onCancel) { Text("Back") }
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(value = pw, onValueChange = { pw = it }, label = { Text("New master password") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = pw2, onValueChange = { pw2 = it }, label = { Text("Repeat new password") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = hint, onValueChange = { if (it.length <= 80) hint = it }, label = { Text("Password hint") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (err.isNotEmpty()) Text(err, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 4.dp))
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !busy,
                onClick = {
                    when {
                        pw.length < 8 -> err = "Use at least 8 characters."
                        pw != pw2 -> err = "The two passwords do not match."
                        hint.isNotBlank() && hint.lowercase().contains(pw.lowercase()) -> err = "The hint must not contain the password."
                        else -> {
                            err = ""
                            busy = true
                            onSave(pw, hint.trim()) { busy = false; err = it }
                        }
                    }
                }
            ) { Text("Save password") }
            OutlinedButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}

@Composable
private fun ListScreen(
    palette: VaultPalette,
    isWide: Boolean,
    items: List<VaultItem>,
    accountCategories: List<String>,
    selectedCat: ItemCategory?,
    selectedSubFilter: String?,
    statusMsg: String,
    showThemes: Boolean,
    currentTheme: String,
    onToggleThemes: () -> Unit,
    onSelectTheme: (String) -> Unit,
    onSelectCat: (ItemCategory?) -> Unit,
    onSelectSubFilter: (String?) -> Unit,
    onSettings: () -> Unit,
    onLock: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (Int) -> Unit,
    onBackup: () -> Unit,
    onRestore: () -> Unit,
    onCopy: (String, String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val q = query.trim().lowercase()

    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    var headerHeightPx by remember { mutableIntStateOf(0) }
    val showSlimBar by remember {
        derivedStateOf { headerHeightPx > 0 && scrollState.value >= headerHeightPx }
    }

    val accountSubFilters = remember(items, accountCategories) {
        val extras = items
            .filter { it.k == ItemCategory.LOGIN && it.c.isNotBlank() }
            .map { it.c.trim() }
            .filter { ext -> accountCategories.none { it.equals(ext, ignoreCase = true) } }
            .distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }
        accountCategories + extras
    }
    val hasUncategorizedLogin = remember(items) {
        items.any { it.k == ItemCategory.LOGIN && it.c.isBlank() }
    }
    val bankSubFilters = remember(items, selectedCat) {
        if (selectedCat == ItemCategory.CARD || selectedCat == ItemCategory.BANK) {
            items
                .filter { it.k == selectedCat }
                .map { it.b.trim().ifBlank { "No bank name" } }
                .distinctBy { it.lowercase() }
                .sortedBy { it.lowercase() }
        } else {
            emptyList()
        }
    }

    val effectiveSubFilter = when {
        selectedSubFilter == null -> null
        selectedCat == ItemCategory.LOGIN -> {
            if (selectedSubFilter == SUB_UNCATEGORIZED) {
                if (hasUncategorizedLogin) SUB_UNCATEGORIZED else null
            } else {
                accountSubFilters.firstOrNull { it.equals(selectedSubFilter, ignoreCase = true) }
            }
        }
        selectedCat == ItemCategory.CARD || selectedCat == ItemCategory.BANK -> {
            bankSubFilters.firstOrNull { it.equals(selectedSubFilter, ignoreCase = true) }
        }
        else -> null
    }

    val indexed = items.mapIndexed { idx, item -> idx to item }.filter { (_, x) ->
        if (selectedCat != null && x.k != selectedCat) return@filter false
        if (effectiveSubFilter != null) {
            when (selectedCat) {
                ItemCategory.LOGIN -> {
                    val ok = if (effectiveSubFilter == SUB_UNCATEGORIZED) {
                        x.c.isBlank()
                    } else {
                        x.c.equals(effectiveSubFilter, ignoreCase = true)
                    }
                    if (!ok) return@filter false
                }
                ItemCategory.CARD, ItemCategory.BANK -> {
                    val bankLabel = x.b.trim().ifBlank { "No bank name" }
                    if (!bankLabel.equals(effectiveSubFilter, ignoreCase = true)) return@filter false
                }
                else -> {}
            }
        }
        if (q.isEmpty()) return@filter true
        val haystack = buildString {
            append(x.n).append(' ').append(x.u).append(' ').append(x.h).append(' ').append(x.t)
            if (x.k == ItemCategory.CARD || x.k == ItemCategory.BANK) append(' ').append(x.b)
            if (x.k == ItemCategory.LOGIN && x.c.isNotBlank()) append(' ').append(x.c)
        }.lowercase()
        haystack.contains(q)
    }

    val bankGroups = indexed
        .filter { it.second.k == ItemCategory.CARD || it.second.k == ItemCategory.BANK }
        .groupBy { it.second.b.trim().ifBlank { "No bank name" } }
        .entries
        .sortedBy { it.key.lowercase() }

    val loginItems = indexed
        .filter { it.second.k == ItemCategory.LOGIN }
        .sortedBy { it.second.n.lowercase() }

    val noteItems = indexed
        .filter { it.second.k == ItemCategory.NOTE }
        .sortedBy { it.second.n.lowercase() }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().verticalScroll(scrollState)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { headerHeightPx = it.size.height }
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("Passwordaty", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onToggleThemes) { Icon(Icons.Default.Palette, contentDescription = "Themes") }
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, contentDescription = "Settings") }
                    IconButton(onClick = onLock) { Icon(Icons.Default.Lock, contentDescription = "Lock") }
                }

                if (showThemes) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ThemeNames.forEach { t ->
                            FilterChip(
                                selected = t == currentTheme,
                                onClick = { onSelectTheme(t) },
                                label = { Text(t) }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search title, username, holder, bank, category, or notes") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = if (query.isNotEmpty()) {
                        {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear search")
                            }
                        }
                    } else null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    FilterChip(selected = selectedCat == null, onClick = { onSelectCat(null) }, label = { Text("All") })
                    ItemCategory.entries.forEach { cat ->
                        FilterChip(selected = selectedCat == cat, onClick = { onSelectCat(cat) }, label = { Text(cat.label) })
                    }
                }

                if (selectedCat == ItemCategory.LOGIN && (accountSubFilters.isNotEmpty() || hasUncategorizedLogin)) {
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        FilterChip(
                            selected = effectiveSubFilter == null,
                            onClick = { onSelectSubFilter(null) },
                            label = { Text("All accounts") }
                        )
                        accountSubFilters.forEach { catName ->
                            FilterChip(
                                selected = effectiveSubFilter.equals(catName, ignoreCase = true),
                                onClick = { onSelectSubFilter(catName) },
                                label = { Text(catName) }
                            )
                        }
                        if (hasUncategorizedLogin) {
                            FilterChip(
                                selected = effectiveSubFilter == SUB_UNCATEGORIZED,
                                onClick = { onSelectSubFilter(SUB_UNCATEGORIZED) },
                                label = { Text("Uncategorized") }
                            )
                        }
                    }
                } else if ((selectedCat == ItemCategory.CARD || selectedCat == ItemCategory.BANK) && bankSubFilters.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        FilterChip(
                            selected = effectiveSubFilter == null,
                            onClick = { onSelectSubFilter(null) },
                            label = { Text("All banks") }
                        )
                        bankSubFilters.forEach { bankName ->
                            FilterChip(
                                selected = effectiveSubFilter.equals(bankName, ignoreCase = true),
                                onClick = { onSelectSubFilter(bankName) },
                                label = { Text(bankName) }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onAdd) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(4.dp)); Text("Add new") }
                    OutlinedButton(onClick = onBackup) { Text("Back up") }
                    OutlinedButton(onClick = onRestore) { Text("Restore") }
                }

                if (statusMsg.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(statusMsg, color = palette.acc, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(Modifier.height(8.dp))
            if (indexed.isEmpty()) {
                Text(
                    if (items.isEmpty()) "Nothing saved yet. Tap Add new." else "Nothing matches.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp)
                )
            } else {
                bankGroups.forEach { (bankName, groupList) ->
                    Text(bankName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 8.dp))
                    AdaptiveGrid(isWide = isWide, items = groupList) { (idx, item) ->
                        VaultItemCard(palette = palette, item = item, onEdit = { onEdit(idx) }, onCopy = onCopy)
                    }
                }
                if (loginItems.isNotEmpty()) {
                    if (selectedCat == null) {
                        Text("Accounts", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 8.dp))
                    }
                    AdaptiveGrid(isWide = isWide, items = loginItems) { (idx, item) ->
                        VaultItemCard(palette = palette, item = item, onEdit = { onEdit(idx) }, onCopy = onCopy)
                    }
                }
                if (noteItems.isNotEmpty()) {
                    if (selectedCat == null) {
                        Text("Notes", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 8.dp))
                    }
                    AdaptiveGrid(isWide = isWide, items = noteItems) { (idx, item) ->
                        VaultItemCard(palette = palette, item = item, onEdit = { onEdit(idx) }, onCopy = onCopy)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }

        if (showSlimBar) {
            val activeLabel = buildString {
                append(selectedCat?.label ?: "All")
                if (effectiveSubFilter != null) {
                    append(" · ")
                    append(if (effectiveSubFilter == SUB_UNCATEGORIZED) "Uncategorized" else effectiveSubFilter)
                }
                append(" (").append(indexed.size).append(")")
            }
            Surface(
                color = palette.bg,
                shadowElevation = 2.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Passwordaty",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            activeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { scope.launch { scrollState.animateScrollTo(0) } },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Default.ArrowUpward, contentDescription = "Back to top", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = onAdd,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Add new", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = {
                                if (!showThemes) onToggleThemes()
                                scope.launch { scrollState.animateScrollTo(0) }
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Default.Palette, contentDescription = "Themes", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = onSettings,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Default.Settings, contentDescription = "Settings", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = onLock,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = "Lock", modifier = Modifier.size(18.dp))
                        }
                    }
                    if (statusMsg.isNotEmpty()) {
                        Text(
                            statusMsg,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.acc,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                    HorizontalDivider(thickness = 1.dp, color = palette.line)
                }
            }
        }
    }
}

@Composable
private fun <T> AdaptiveGrid(isWide: Boolean, items: List<T>, content: @Composable (T) -> Unit) {
    if (!isWide) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            items.forEach { content(it) }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            items.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.weight(1f)) { content(pair[0]) }
                    Box(Modifier.weight(1f)) { if (pair.size > 1) content(pair[1]) }
                }
            }
        }
    }
}

@Composable
private fun VaultItemCard(
    palette: VaultPalette,
    item: VaultItem,
    onEdit: () -> Unit,
    onCopy: (String, String) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, palette.line)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(item.n, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (item.k == ItemCategory.NOTE && item.t.isNotBlank()) {
                    TextButton(onClick = { onCopy(item.t, "Note") }) { Text("Copy") }
                }
                TextButton(onClick = onEdit) { Text("Edit") }
            }
            val subLabel = if (item.k == ItemCategory.LOGIN && item.c.isNotBlank()) {
                "${item.k.label} · ${item.c}"
            } else {
                item.k.label
            }
            Text(subLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))

            when (item.k) {
                ItemCategory.LOGIN -> {
                    if (item.u.isNotBlank()) FieldRow("Username", item.u, false, onCopy)
                    if (item.p.isNotBlank()) FieldRow("Password", item.p, true, onCopy)
                }
                ItemCategory.CARD -> {
                    val cleanNum = normalizeDigits(item.num)
                    if (item.b.isNotBlank()) FieldRow("Bank name", item.b, false, onCopy)
                    if (item.h.isNotBlank()) FieldRow("Name on card", item.h, false, onCopy)
                    if (cleanNum.isNotBlank()) FieldRow("Card number", cleanNum.chunked(4).joinToString(" "), true) { _, lbl -> onCopy(cleanNum, lbl) }
                    if (item.mm.isNotBlank()) FieldRow("Expiry month (MM)", item.mm, false, onCopy)
                    if (item.yy.isNotBlank()) FieldRow("Expiry year (YY)", item.yy, false, onCopy)
                    if (item.cvv.isNotBlank()) FieldRow("CVV", item.cvv, true, onCopy)
                }
                ItemCategory.BANK -> {
                    if (item.b.isNotBlank()) FieldRow("Bank name", item.b, false, onCopy)
                    if (item.h.isNotBlank()) FieldRow("Account holder name", item.h, false, onCopy)
                    if (item.acc.isNotBlank()) FieldRow("Account number", item.acc, true, onCopy)
                    if (item.iban.isNotBlank()) FieldRow("IBAN", item.iban, true, onCopy)
                }
                ItemCategory.NOTE -> {
                    if (item.t.isNotBlank()) {
                        Text(item.t, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (item.k != ItemCategory.NOTE && item.t.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(item.t, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun FieldRow(label: String, value: String, secret: Boolean, onCopy: (String, String) -> Unit) {
    var shown by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (secret && !shown) "••••••••" else value)
        }
        if (secret) {
            TextButton(onClick = { shown = !shown }) { Text(if (shown) "Hide" else "Show") }
        }
        TextButton(onClick = { onCopy(value, label) }) { Text("Copy") }
    }
}

@Composable
private fun EditScreen(
    existing: VaultItem?,
    initialCategory: ItemCategory,
    defaultHolderName: String,
    accountCategories: List<String>,
    existingBanks: List<String>,
    onCopy: (String, String, (String) -> Unit) -> Unit,
    onCancel: () -> Unit,
    onSave: (VaultItem) -> Unit,
    onDelete: (() -> Unit)?
) {
    var cat by remember { mutableStateOf(existing?.k ?: initialCategory) }
    val initialIsFinancial = (existing?.k ?: initialCategory).let { it == ItemCategory.CARD || it == ItemCategory.BANK }
    var title by remember { mutableStateOf(existing?.n ?: "") }
    var accountCat by remember { mutableStateOf(existing?.c ?: "") }
    var user by remember { mutableStateOf(existing?.u ?: "") }
    var pass by remember { mutableStateOf(existing?.p ?: "") }
    var bank by remember { mutableStateOf(existing?.b ?: "") }
    var holder by remember {
        mutableStateOf(
            existing?.h?.ifBlank { if (initialIsFinancial) defaultHolderName else "" }
                ?: if (initialIsFinancial) defaultHolderName else ""
        )
    }
    var num by remember { mutableStateOf(normalizeDigits(existing?.num ?: "")) }
    var mm by remember { mutableStateOf(normalizeDigits(existing?.mm ?: "")) }
    var yy by remember { mutableStateOf(normalizeDigits(existing?.yy ?: "")) }
    var cvv by remember { mutableStateOf(normalizeDigits(existing?.cvv ?: "")) }
    var acc by remember { mutableStateOf(existing?.acc ?: "") }
    var iban by remember { mutableStateOf(existing?.iban ?: "") }
    var notes by remember { mutableStateOf(existing?.t ?: "") }
    var genLen by remember { mutableStateOf(16f) }
    var genMsg by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var armedDel by remember { mutableStateOf(false) }

    val mmFocus = remember { FocusRequester() }
    val yyFocus = remember { FocusRequester() }
    val cvvFocus = remember { FocusRequester() }
    val notesFocus = remember { FocusRequester() }

    val selectableCategories = remember(accountCategories, existing?.c) {
        val list = accountCategories.toMutableList()
        val cur = existing?.c?.trim() ?: ""
        if (cur.isNotEmpty() && list.none { it.equals(cur, ignoreCase = true) }) {
            list.add(cur)
        }
        list
    }

    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        Text(if (existing == null) "Add new" else "Edit", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))

        if (existing == null) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                ItemCategory.entries.forEach { c ->
                    FilterChip(
                        selected = cat == c,
                        onClick = {
                            cat = c
                            if ((c == ItemCategory.CARD || c == ItemCategory.BANK) && holder.isBlank()) {
                                holder = defaultHolderName
                            }
                        },
                        label = { Text(c.label) }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        val titlePlaceholder = when (cat) {
            ItemCategory.LOGIN -> "App or website name"
            ItemCategory.CARD -> "Visa / Mastercard"
            ItemCategory.BANK -> "Savings / Current account"
            ItemCategory.NOTE -> "Note title"
        }
        OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, placeholder = { Text(titlePlaceholder) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))

        when (cat) {
            ItemCategory.LOGIN -> {
                if (selectableCategories.isNotEmpty()) {
                    Text("Category (optional)", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        FilterChip(
                            selected = accountCat.isBlank(),
                            onClick = { accountCat = "" },
                            label = { Text("None") }
                        )
                        selectableCategories.forEach { option ->
                            FilterChip(
                                selected = accountCat.equals(option, ignoreCase = true),
                                onClick = { accountCat = option },
                                label = { Text(option) }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                OutlinedTextField(value = user, onValueChange = { user = it }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = pass, onValueChange = { pass = it }, label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp)) {
                        Text("Password generator — Length: ${genLen.toInt()}", fontWeight = FontWeight.Bold)
                        Slider(value = genLen, onValueChange = { genLen = it }, valueRange = 8f..20f, steps = 11)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                val len = genLen.toInt()
                                pass = CryptoEngine.generatePassword(len)
                                genMsg = "Generated $len-character password."
                            }) { Text("Generate") }
                            OutlinedButton(onClick = {
                                if (pass.isNotEmpty()) onCopy(pass, "Password") { genMsg = it }
                                else genMsg = "Enter or generate a password first."
                            }) { Text("Copy") }
                        }
                        if (genMsg.isNotEmpty()) Text(genMsg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            ItemCategory.CARD -> {
                BankFieldWithSuggestions(bank, existingBanks) { bank = it }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = holder, onValueChange = { holder = it }, label = { Text("Name on card") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = num,
                    onValueChange = {
                        val cleaned = normalizeDigits(it).take(16)
                        val grewToFull = num.length < 16 && cleaned.length == 16
                        num = cleaned
                        if (grewToFull) runCatching { mmFocus.requestFocus() }
                    },
                    label = { Text("Card number (${num.length} / 16)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                    keyboardActions = KeyboardActions(onNext = { runCatching { mmFocus.requestFocus() } }),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = mm,
                        onValueChange = {
                            val cleaned = normalizeDigits(it).take(2)
                            val grewToFull = mm.length < 2 && cleaned.length == 2
                            mm = cleaned
                            if (grewToFull) runCatching { yyFocus.requestFocus() }
                        },
                        label = { Text("MM") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        keyboardActions = KeyboardActions(onNext = { runCatching { yyFocus.requestFocus() } }),
                        singleLine = true,
                        modifier = Modifier.weight(1f).focusRequester(mmFocus)
                    )
                    OutlinedTextField(
                        value = yy,
                        onValueChange = {
                            val cleaned = normalizeDigits(it).take(4)
                            val twoDone = yy.length < 2 && cleaned.length == 2 && cleaned != "20" && cleaned != "19"
                            val fourDone = yy.length < 4 && cleaned.length == 4
                            yy = cleaned
                            if (twoDone || fourDone) runCatching { cvvFocus.requestFocus() }
                        },
                        label = { Text("YY") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        keyboardActions = KeyboardActions(onNext = { runCatching { cvvFocus.requestFocus() } }),
                        singleLine = true,
                        modifier = Modifier.weight(1f).focusRequester(yyFocus)
                    )
                    OutlinedTextField(
                        value = cvv,
                        onValueChange = {
                            val cleaned = normalizeDigits(it).take(4)
                            val grewToFull = cvv.length < 4 && cleaned.length == 4
                            cvv = cleaned
                            if (grewToFull) runCatching { notesFocus.requestFocus() }
                        },
                        label = { Text("CVV") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        keyboardActions = KeyboardActions(onNext = { runCatching { notesFocus.requestFocus() } }),
                        singleLine = true,
                        modifier = Modifier.weight(1f).focusRequester(cvvFocus)
                    )
                }
            }
            ItemCategory.BANK -> {
                BankFieldWithSuggestions(bank, existingBanks) { bank = it }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = holder, onValueChange = { holder = it }, label = { Text("Account holder name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = acc, onValueChange = { acc = it }, label = { Text("Account number") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = iban, onValueChange = { iban = it }, label = { Text("IBAN") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            ItemCategory.NOTE -> {
                // Note body uses the text field below with extra vertical space.
            }
        }

        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = notes,
            onValueChange = { notes = it },
            label = { Text(if (cat == ItemCategory.NOTE) "Note content" else "Notes") },
            minLines = if (cat == ItemCategory.NOTE) 6 else 3,
            modifier = Modifier.fillMaxWidth().focusRequester(notesFocus)
        )
        if (err.isNotEmpty()) Text(err, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 4.dp))
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val nTrim = title.trim()
                val bad = when {
                    nTrim.isEmpty() -> "Enter a title."
                    cat == ItemCategory.LOGIN && pass.isEmpty() -> "Enter a password."
                    cat == ItemCategory.CARD && !Regex("^\\d{12,16}$").matches(num) -> "Card number must be 12 to 16 digits."
                    cat == ItemCategory.CARD && !Regex("^(0?[1-9]|1[0-2])$").matches(mm) -> "Month must be 1 to 12."
                    cat == ItemCategory.CARD && !Regex("^(\\d\\d|20\\d\\d)$").matches(yy) -> "Enter the year as 2 or 4 digits."
                    cat == ItemCategory.CARD && cvv.isNotEmpty() && !Regex("^\\d{3,4}$").matches(cvv) -> "CVV must be 3 or 4 digits."
                    cat == ItemCategory.BANK && acc.isBlank() && iban.isBlank() -> "Enter an account number or IBAN."
                    cat == ItemCategory.NOTE && notes.isBlank() -> "Enter note text."
                    else -> ""
                }
                if (bad.isNotEmpty()) {
                    err = bad
                } else {
                    val cleanMm = if (cat == ItemCategory.CARD && mm.trim().length == 1) mm.trim().padStart(2, '0') else mm.trim()
                    onSave(
                        VaultItem(
                            k = cat,
                            n = nTrim,
                            u = if (cat == ItemCategory.LOGIN) user.trim() else "",
                            p = if (cat == ItemCategory.LOGIN) pass else "",
                            b = if (cat == ItemCategory.CARD || cat == ItemCategory.BANK) bank.trim() else "",
                            h = if (cat == ItemCategory.CARD || cat == ItemCategory.BANK) holder.trim() else "",
                            num = if (cat == ItemCategory.CARD) num else "",
                            mm = if (cat == ItemCategory.CARD) cleanMm else "",
                            yy = if (cat == ItemCategory.CARD) yy.trim() else "",
                            cvv = if (cat == ItemCategory.CARD) cvv.trim() else "",
                            acc = if (cat == ItemCategory.BANK) acc.trim() else "",
                            iban = if (cat == ItemCategory.BANK) iban.trim() else "",
                            t = notes.trim(),
                            c = if (cat == ItemCategory.LOGIN) accountCat.trim() else ""
                        )
                    )
                }
            }) { Text("Save") }
            OutlinedButton(onClick = onCancel) { Text("Cancel") }
            if (onDelete != null) {
                TextButton(onClick = { if (armedDel) onDelete() else armedDel = true }) {
                    Text(if (armedDel) "Tap again to delete" else "Delete", color = MaterialTheme.colorScheme.error)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun BankFieldWithSuggestions(bank: String, existingBanks: List<String>, onChange: (String) -> Unit) {
    Column {
        OutlinedTextField(value = bank, onValueChange = onChange, label = { Text("Bank name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        val matches = existingBanks.filter { it.lowercase().startsWith(bank.trim().lowercase()) && !it.equals(bank.trim(), ignoreCase = true) }
        if (matches.isNotEmpty()) {
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                matches.forEach { suggestion ->
                    AssistChip(onClick = { onChange(suggestion) }, label = { Text(suggestion) })
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    store: VaultStore,
    notice: String,
    canUseBio: Boolean,
    bioEnabled: Boolean,
    accountCategories: List<String>,
    categoryCounts: Map<String, Int>,
    onAddCategory: (String) -> Boolean,
    onRemoveCategory: (String) -> Unit,
    onBack: () -> Unit,
    onToggleBio: (Boolean) -> Unit,
    onChangePassword: () -> Unit
) {
    var name by remember { mutableStateOf(store.defaultHolderName) }
    var nameSavedMsg by remember { mutableStateOf("") }
    var newCat by remember { mutableStateOf("") }
    var catErr by remember { mutableStateOf("") }
    var armedRemoveCat by remember { mutableStateOf<String?>(null) }
    var autoLock by remember { mutableStateOf(store.autoLockMs) }
    var autoClear by remember { mutableStateOf(store.autoClearClipboard) }
    val options = listOf(
        60_000L to "1 minute",
        120_000L to "2 minutes",
        300_000L to "5 minutes",
        600_000L to "10 minutes",
        0L to "Never"
    )

    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = onBack) { Text("Back") }
        }
        if (notice.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(notice, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(12.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Text("Default holder name", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Auto-fills Name on card and Account holder name when adding a new card or bank account.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = name, onValueChange = { name = it; nameSavedMsg = "" }, label = { Text("My name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { store.defaultHolderName = name; nameSavedMsg = "Saved." }) { Text("Save name") }
                    if (nameSavedMsg.isNotEmpty()) Text(nameSavedMsg, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Text("Account categories", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Organize accounts and filter them from the list. Removing a category moves its accounts to Uncategorized.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = newCat,
                        onValueChange = { newCat = it; catErr = "" },
                        label = { Text("New category") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        val clean = newCat.trim()
                        when {
                            clean.isEmpty() -> catErr = "Enter a category name."
                            accountCategories.any { it.equals(clean, ignoreCase = true) } -> catErr = "Already exists."
                            onAddCategory(clean) -> {
                                newCat = ""
                                catErr = ""
                                armedRemoveCat = null
                            }
                            else -> catErr = "Could not add category."
                        }
                    }) { Text("Add") }
                }
                if (catErr.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(catErr, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(8.dp))
                if (accountCategories.isEmpty()) {
                    Text("No custom categories yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    accountCategories.forEachIndexed { idx, catName ->
                        if (idx > 0) HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                        val count = categoryCounts[catName.lowercase()] ?: 0
                        val armed = armedRemoveCat.equals(catName, ignoreCase = true)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(catName, fontWeight = FontWeight.Medium)
                                Text(
                                    "$count account${if (count == 1) "" else "s"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = {
                                if (armed) {
                                    armedRemoveCat = null
                                    onRemoveCategory(catName)
                                } else {
                                    armedRemoveCat = catName
                                }
                            }) {
                                Text(
                                    if (armed) "Tap again to remove" else "Remove",
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Text("Security & Timer", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text("Auto-lock after inactivity (switching apps will not lock immediately):")
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    options.forEach { (ms, label) ->
                        FilterChip(
                            selected = autoLock == ms,
                            onClick = { autoLock = ms; store.autoLockMs = ms },
                            label = { Text(label) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Checkbox(checked = autoClear, onCheckedChange = { autoClear = it; store.autoClearClipboard = it })
                    Text("Clear copied secrets after 30 seconds")
                }
                if (canUseBio) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Checkbox(checked = bioEnabled, onCheckedChange = { onToggleBio(it) })
                        Text("Unlock with Fingerprint / Face")
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Text("Master password", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Update your master password and hint without losing saved items.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onChangePassword) { Text("Change master password") }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun BackupScreen(rawJson: String, onBack: () -> Unit, onCopy: (String, String, (String) -> Unit) -> Unit) {
    val context = LocalContext.current
    var msg by remember { mutableStateOf("") }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(rawJson.toByteArray(Charsets.UTF_8)) }
                msg = "Backup saved."
            }.onFailure { msg = "Could not save backup file." }
        }
    }

    Column {
        Text("Back up", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text("The backup is encrypted. You need your master password or recovery key to restore it.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { saveLauncher.launch("passwordaty-backup-${LocalDate.now()}.json") }) { Text("Save backup file") }
            OutlinedButton(onClick = { onCopy(rawJson, "Backup text") { msg = it } }) { Text("Copy text") }
            OutlinedButton(onClick = onBack) { Text("Back") }
        }
        if (msg.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(msg, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun RestoreScreen(hasExisting: Boolean, onCancel: () -> Unit, onRestore: (String, String, (String) -> Unit) -> Unit) {
    val context = LocalContext.current
    var txt by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var armed by remember { mutableStateOf(false) }

    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                txt = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                err = ""
            }.onFailure { err = "Could not read selected file." }
        }
    }

    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        Text("Restore", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text("Restoring replaces everything saved here with the backup.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = { openLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }) {
            Text("Choose backup file")
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = txt, onValueChange = { txt = it }, label = { Text("Or paste backup text") }, minLines = 3, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = secret, onValueChange = { secret = it }, label = { Text("Master password or recovery key") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
        if (err.isNotEmpty()) Text(err, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 4.dp))
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                if (txt.isBlank()) {
                    err = "Choose a backup file or paste the backup text."
                } else if (hasExisting && !armed) {
                    armed = true
                    err = ""
                } else {
                    onRestore(txt.trim(), secret) { err = it }
                }
            }) { Text(if (armed) "Tap again to replace data" else "Restore backup") }
            OutlinedButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}
