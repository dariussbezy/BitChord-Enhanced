package com.bitchord.app.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bitchord.app.ui.kit.tr
import com.music.bitchord.data.auth.AccountStore
import com.music.bitchord.data.auth.GoogleAccountSession
import com.music.bitchord.data.auth.YouTubeProfile
import com.music.bitchord.data.auth.profileIdOf
import com.music.bitchord.data.auth.sessionIdOf
import com.music.bitchord.data.innertube.AccountBridge
import com.music.bitchord.data.innertube.AuthBridge
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What the sign-in page had to give. */
data class SignInCapture(
    val cookie: String, val pageId: String?, val dataSyncId: String?, val authUser: String?,
    val visitorData: String?, val clientVersion: String?, val loggedIn: Boolean,
)

/** The YouTube Music account: who is signed in, as whom they listen, and the way in and out. */
object Auth {
    private const val COOKIE = "ytmusic.cookie"
    private val scope: CoroutineScope = MainScope()
    private val json = Json { ignoreUnknownKeys = true }

    var signedIn by mutableStateOf(false); private set
    var accountName by mutableStateOf<String?>(null); private set
    var accountEmail by mutableStateOf<String?>(null); private set
    var accountPhotoUrl by mutableStateOf<String?>(null); private set
    var loginPresented by mutableStateOf(false)
    var sessionUnavailableReason by mutableStateOf<String?>(null)
    var accounts by mutableStateOf<List<GoogleAccountSession>>(emptyList()); private set
    var listeningAs by mutableStateOf<GoogleAccountSession?>(null); private set
    var isRefreshingChannels by mutableStateOf(false); private set

    /** Goes up with every change of who is listening: pages load again for it. */
    var sessionEpoch by mutableIntStateOf(0); private set

    /** What has to forget the last session with it. */
    val onSessionChange = mutableListOf<() -> Unit>()

    @Serializable private class AccountInfo(val name: String, val email: String = "", val photoUrl: String? = null)
    @Serializable private class DiscoveredProfile(
        val profileId: String, val name: String, val handle: String? = null, val avatar: String? = null, val pageId: String? = null,
        val dataSyncId: String? = null, val authUser: String? = null, val isBrandAccount: Boolean? = null,
    )

    fun start() {
        AccountStore.recoverPendingTransition()
        restore()
        if (sessionUnavailableReason == null && AccountStore.hasPendingTransition()) {
            sessionUnavailableReason = tr("An account switch was interrupted and could not be finished. Choose the account to continue as.")
        }
    }

    private fun changed() {
        sessionEpoch++
        onSessionChange.forEach { it() }
    }

    fun restore() {
        sessionUnavailableReason = null
        AccountStore.restore()
        val cookie = AccountStore.activeAccount()?.cookie ?: Secrets.get(COOKIE) ?: return
        if (!AuthBridge.applyCookie(cookie)) {
            sessionUnavailableReason = tr("Your saved session could not be restored. Sign in again to continue.")
            return
        }
        signedIn = true
        changed()
        refreshAccounts()
        listeningAs?.let(::showIdentity)
        scope.launch { refreshAccount() }
    }

    private fun showIdentity(account: GoogleAccountSession) {
        accountName = account.displayName
        accountEmail = account.email
        accountPhotoUrl = account.activeProfile?.avatar
    }

    private suspend fun ensureSession(): Pair<Boolean, String?> = suspendCancellableCoroutine { wait ->
        AuthBridge.ensureSession { ok, message -> if (wait.isActive) wait.resume(ok to message) }
    }

    private suspend fun account(): Pair<AccountInfo?, String?> = suspendCancellableCoroutine { wait ->
        AccountBridge.account { text, message ->
            val info = text?.let { runCatching { json.decodeFromString<AccountInfo>(it) }.getOrNull() }
            if (wait.isActive) wait.resume(info to message)
        }
    }

    /** Takes a fresh sign-in, checked with YouTube first. The old session stays until it holds. */
    suspend fun accept(session: SignInCapture): Boolean {
        val previous = AccountStore.activeAccount()?.cookie ?: Secrets.get(COOKIE)
        val unusable = tr("Google gave a session this app could not use. Try signing in again.")
        if (!session.loggedIn || !AuthBridge.hasApiSid(session.cookie) || !AuthBridge.applyCookie(session.cookie)) {
            sessionUnavailableReason = unusable
            return false
        }
        AuthBridge.adoptSessionScope(session.pageId, session.dataSyncId, session.authUser, session.visitorData, session.clientVersion, true)
        val generation = AuthBridge.sessionGeneration()
        fun fail(why: String): Boolean {
            if (AuthBridge.sessionGeneration() == generation) {
                if (AccountStore.activeAccount() != null) AccountStore.restore()
                else { AuthBridge.applyCookie(previous); AuthBridge.clearChannelOverride() }
                sessionUnavailableReason = why
            }
            return false
        }
        if (!ensureSession().first) return fail(unusable)
        val info = account().first ?: return fail(unusable)
        val id = accounts.firstOrNull { info.email.isNotEmpty() && it.email.equals(info.email, ignoreCase = true) }?.accountId
            ?: sessionIdOf(session.cookie, session.dataSyncId)
        val saved = AccountStore.record(
            id, session.cookie, info.name, info.email,
            listOf(YouTubeProfile(profileIdOf(session.pageId, session.dataSyncId, info.name), info.name,
                pageId = session.pageId, dataSyncId = session.dataSyncId, authUser = session.authUser)),
        )
        refreshAccounts()
        if (!saved) return fail(tr("Your account was verified, but its session could not be saved. Try again."))
        Secrets.put(COOKIE, session.cookie)
        sessionUnavailableReason = null
        signedIn = true
        accountName = info.name
        accountEmail = info.email
        accountPhotoUrl = info.photoUrl
        changed()
        scope.launch { refreshAccount(); refreshChannels() }
        return true
    }

    /** Whether [message] is YouTube saying the session is over; if so, the app says it too. */
    fun reportIfExpired(message: String?): Boolean {
        if (!AuthBridge.isSessionExpired(message)) return false
        scope.launch {
            if (!signedIn) return@launch
            AuthBridge.applyCookie(null)
            signedIn = false
            sessionUnavailableReason = tr("Your session has expired. Sign in again to continue.")
            changed()
        }
        return true
    }

    fun signOut() = AccountStore.activeAccount()?.let { removeAccount(it.accountId) } ?: leave()

    private fun leave(): Boolean {
        Secrets.put(COOKIE, null)
        AuthBridge.applyCookie(null)
        signedIn = false
        accountName = null; accountEmail = null; accountPhotoUrl = null
        sessionUnavailableReason = null
        changed()
        refreshAccounts()
        return true
    }

    fun removeAccount(accountId: String): Boolean {
        val active = AccountStore.activeAccount()?.accountId == accountId
        if (!AccountStore.forget(accountId)) {
            sessionUnavailableReason = tr("The account could not be removed. Try again.")
            return false
        }
        if (!active) { refreshAccounts(); return true }
        AccountStore.clearTransition()
        val remaining = AccountStore.activeAccount() ?: return leave()
        AccountStore.restore()
        Secrets.put(COOKIE, remaining.cookie)
        signedIn = true
        follow()
        return true
    }

    private fun follow() {
        changed()
        refreshAccounts()
        listeningAs?.let(::showIdentity)
        scope.launch { refreshAccount() }
    }

    fun select(accountId: String?, profileId: String?) {
        val previous = AccountStore.activeSelection()
        AccountStore.select(accountId, profileId)
        refreshAccounts()
        val now = AccountStore.activeSelection()
        if (previous?.account?.accountId != now?.account?.accountId || previous?.profile?.profileId != now?.profile?.profileId) follow()
    }

    fun stepProfile(forward: Boolean): Boolean = AccountStore.step(forward).also { if (it) follow() }

    /** The personal channel and the brand ones under this account. */
    suspend fun refreshChannels() {
        val account = AccountStore.activeAccount()
        if (!signedIn || isRefreshingChannels || account == null) return
        val epoch = sessionEpoch
        isRefreshingChannels = true
        try {
            val (text, message) = suspendCancellableCoroutine { wait ->
                AccountBridge.channelList { text, message -> if (wait.isActive) wait.resume(text to message) }
            }
            if (sessionEpoch != epoch || !signedIn || listeningAs?.accountId != account.accountId) return
            val found = text?.let { runCatching { json.decodeFromString<List<DiscoveredProfile>>(it) }.getOrNull() }
            if (found == null) { if (message != null) sessionUnavailableReason = message; return }
            if (found.isEmpty()) return
            val active = AccountStore.activeSelection()?.profile
            var profiles = found.map { new ->
                val old = account.profiles.firstOrNull { it.profileId == new.profileId }
                YouTubeProfile(new.profileId, new.name, new.handle ?: old?.handle.orEmpty(), new.avatar ?: old?.avatar, new.pageId ?: old?.pageId,
                    new.dataSyncId ?: old?.dataSyncId, new.authUser ?: old?.authUser ?: active?.authUser, new.isBrandAccount ?: (new.pageId != null))
            }
            if (active != null && profiles.none { it.profileId == active.profileId }) profiles = listOf(active) + profiles
            if (AccountStore.refreshProfiles(account.accountId, profiles)) { sessionUnavailableReason = null; refreshAccounts() }
            else sessionUnavailableReason = tr("The channel list could not be saved. Try again.")
        } finally {
            isRefreshingChannels = false
        }
    }

    private fun refreshAccounts() {
        accounts = AccountStore.accounts()
        listeningAs = AccountStore.activeSelection()?.let { it.account.copy(activeProfileId = it.profile.profileId) } ?: accounts.firstOrNull()
    }

    private suspend fun refreshAccount() {
        val epoch = sessionEpoch
        val unverified = tr("Your saved session could not be verified.")
        val (ok, why) = ensureSession()
        if (!ok) { if (sessionEpoch == epoch) sessionUnavailableReason = why ?: unverified; return }
        val (info, message) = account()
        if (!signedIn || sessionEpoch != epoch) return
        if (info == null) { sessionUnavailableReason = message ?: unverified; return }
        accountName = info.name
        accountEmail = info.email
        accountPhotoUrl = info.photoUrl
        sessionUnavailableReason = null
    }
}

val GoogleAccountSession.displayName: String get() = name.ifEmpty { email.ifEmpty { accountId.take(8) } }
val GoogleAccountSession.activeProfile: YouTubeProfile? get() = profiles.firstOrNull { it.profileId == activeProfileId } ?: profiles.firstOrNull()
val YouTubeProfile.subtitle: String get() = handle.ifEmpty { name }
