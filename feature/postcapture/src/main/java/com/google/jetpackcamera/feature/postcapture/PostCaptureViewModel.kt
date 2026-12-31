/*
 * Copyright (C) 2025 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.google.jetpackcamera.feature.postcapture

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Player.COMMAND_CHANGE_MEDIA_ITEMS
import androidx.media3.common.Player.COMMAND_PLAY_PAUSE
import androidx.media3.common.Player.COMMAND_PREPARE
import androidx.media3.common.Player.COMMAND_SET_MEDIA_ITEM
import androidx.media3.exoplayer.ExoPlayer
import com.google.jetpackcamera.data.media.MediaRepository
import com.google.jetpackcamera.model.Media
import com.google.jetpackcamera.model.MediaDescriptor
import com.google.jetpackcamera.ui.controller.SnackBarController
import com.google.jetpackcamera.ui.controller.impl.SnackBarControllerImpl
import com.google.jetpackcamera.ui.uistate.SnackBarUiState
import com.google.jetpackcamera.ui.uistate.SnackbarData
import com.google.jetpackcamera.ui.uistate.postcapture.DeleteButtonUiState
import com.google.jetpackcamera.ui.uistate.postcapture.MediaViewerUiState
import com.google.jetpackcamera.ui.uistate.postcapture.PostCaptureUiState
import com.google.jetpackcamera.ui.uistate.postcapture.ShareButtonUiState
import com.google.jetpackcamera.ui.uistateadapter.postcapture.from
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "PostCaptureViewModel"

@HiltViewModel
class PostCaptureViewModel @Inject constructor(
    private val mediaRepository: MediaRepository,
    @ApplicationContext private val context: Context
) : ViewModel() {

    /**
     * Events that can be emitted from the [PostCaptureViewModel] to the UI.
     */
    sealed class PostCaptureEvent {
        /**
         * Event to request sharing a specific media item.
         *
         * @param media The [MediaDescriptor.Content] of the media to be shared.
         */
        data class ShareMedia(val media: MediaDescriptor.Content) : PostCaptureEvent()
    }

    private val _uiEvents = Channel<PostCaptureEvent>()
    val uiEvents: ReceiveChannel<PostCaptureEvent> = _uiEvents

    private val isDeletingOrDeleted = AtomicBoolean(false)

    private var player: ExoPlayer? = null

    private val playerState = MutableStateFlow<PlayerState>(PlayerState.Unavailable)
    private val playerListener = object : Player.Listener {
        /**
         * This callback is the single source of truth for
         * what the UI is allowed to do.
         */
        override fun onAvailableCommandsChanged(commands: Player.Commands) {
            super.onAvailableCommandsChanged(commands)
            updatePlayerState(commands)
        }
    }

    /**
     * This flow maps the latest [MediaRepository.currentMedia] and its loaded [Media] counterpart to a [Pair]
     *
     * - [Pair.first] - [MediaDescriptor]
     * - [Pair.second] - [Media]
     */
    private val loadedMediaFlow: StateFlow<Pair<MediaDescriptor, Media>> =
        mediaRepository.currentMedia
            .filter { !isDeletingOrDeleted.get() }
            .map { mediaDescriptor -> mediaDescriptor to mediaRepository.load(mediaDescriptor) }
            .distinctUntilChanged()
            .onEach { (_, media) ->
                when {
                    media is Media.Video -> {
                        if (player == null) {
                            initPlayer()
                        }
                    }
                    player != null -> {
                        releasePlayer()
                    }
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = (MediaDescriptor.None to Media.None)
            )

    val postCaptureUiState: StateFlow<PostCaptureUiState> =
        combine(
            loadedMediaFlow,
            playerState.map { it is PlayerState.Available }.distinctUntilChanged()
        ) { mediaPair, isPlayerAvailable ->
            PostCaptureUiState.Ready(
                viewerUiState = MediaViewerUiState.from(
                    mediaPair.first,
                    mediaPair.second,
                    player,
                    isPlayerAvailable
                ),
                shareButtonUiState = ShareButtonUiState.from(mediaPair.first),
                deleteButtonUiState = DeleteButtonUiState.from(mediaPair.first)
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = PostCaptureUiState.Loading
        )

    /** FilmMaster: the loaded item together with how to show it, for the viewer's pages. */
    internal val shownMedia: StateFlow<ShownMedia?> =
        combine(
            loadedMediaFlow,
            playerState.map { it is PlayerState.Available }.distinctUntilChanged()
        ) { (descriptor, media), isPlayerAvailable ->
            ShownMedia(
                descriptor,
                MediaViewerUiState.from(descriptor, media, player, isPlayerAvailable)
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // FilmMaster: browse every photo and video the app has captured, newest first.
    private val capturedMediaList = MutableStateFlow<List<MediaDescriptor.Content>>(emptyList())
    private var hasBrowsed = false
    private var pendingBrowseUri: android.net.Uri? = null

    /** Every saved photo and video, newest first. */
    val mediaList: StateFlow<List<MediaDescriptor.Content>> = capturedMediaList.asStateFlow()

    /** The item to show; it may still be loading. */
    val currentMedia: StateFlow<MediaDescriptor> = mediaRepository.currentMedia

    init {
        viewModelScope.launch {
            capturedMediaList.value = mediaRepository.getCapturedMediaList()
        }
        // Start playback once a video reached by swiping has loaded.
        viewModelScope.launch {
            loadedMediaFlow.collect { (descriptor, media) ->
                val target = pendingBrowseUri
                if (target != null && (descriptor as? MediaDescriptor.Content)?.uri == target) {
                    pendingBrowseUri = null
                    if (media is Media.Video) loadCurrentVideo()
                }
            }
        }
    }

    /** FilmMaster: true over the lock screen, until [showOlder]. */
    val olderHidden: StateFlow<Boolean> = mediaRepository.olderMediaHidden

    /** FilmMaster: lists the shots from before the lock screen camera opened too. */
    fun showOlder() {
        mediaRepository.showOlderMedia()
        viewModelScope.launch { capturedMediaList.value = mediaRepository.getCapturedMediaList() }
    }

    /** FilmMaster: stops the video, so Clean Up's own sound can be heard. */
    fun pauseVideo() {
        player?.pause()
    }

    /** FilmMaster: shows [uri], just saved (a Clean Up copy). */
    fun showNew(uri: Uri) {
        viewModelScope.launch {
            val list = mediaRepository.getCapturedMediaList()
            capturedMediaList.value = list
            val item = list.firstOrNull { it.uri == uri } ?: return@launch
            hasBrowsed = true
            pendingBrowseUri = uri
            mediaRepository.setCurrentMedia(item)
        }
    }

    /** The video on screen, or null for a photo. */
    val currentVideo: Uri?
        get() = (currentMediaDescriptor as? MediaDescriptor.Content.Video)?.uri

    /** FilmMaster: the photo on screen, or null for a video. */
    val currentPhoto: Uri?
        get() = (currentMediaDescriptor as? MediaDescriptor.Content.Image)?.uri

    /** Shows [target], reached by swiping or from the filmstrip. */
    fun showMedia(target: MediaDescriptor.Content) {
        val currentUri = (mediaRepository.currentMedia.value as? MediaDescriptor.Content)?.uri
        if (target.uri == currentUri) return
        player?.pause()
        hasBrowsed = true
        pendingBrowseUri = target.uri
        mediaRepository.setCurrentMedia(target)
    }

    private val currentMediaDescriptor: MediaDescriptor.Content?
        get() = (loadedMediaFlow.value.first as? MediaDescriptor.Content)
            ?: (mediaRepository.currentMedia.value as? MediaDescriptor.Content)

    private val _snackBarUiState: MutableStateFlow<SnackBarUiState.Enabled> =
        MutableStateFlow(SnackBarUiState.Enabled())
    val snackBarUiState: StateFlow<SnackBarUiState.Enabled> =
        _snackBarUiState.asStateFlow()
    val snackBarController: SnackBarController = SnackBarControllerImpl(
        snackBarUiState = _snackBarUiState,
        coroutineContext = viewModelScope.coroutineContext
    )

    // todo(kc): improve cache cleanup strategy
    override fun onCleared() {
        releasePlayer()
        if (hasBrowsed) {
            // Next time the viewer opens, start from the newest item again.
            mediaRepository.setCurrentMedia(mediaRepository.lastCapturedMedia.value)
        }
        mediaRepository.clearCurrentCachedMedia()
    }

    private fun updatePlayerState(commands: Player.Commands?) {
        viewModelScope.launch {
            playerState.update {
                if (commands == null) {
                    PlayerState.Unavailable
                } else {
                    PlayerState.Available(
                        canPrepare = commands.contains(COMMAND_PREPARE),
                        canPlayPause = commands.contains(COMMAND_PLAY_PAUSE),
                        canSetMediaItem = commands.contains(COMMAND_SET_MEDIA_ITEM),
                        canChangeMediaItem = commands.contains(COMMAND_CHANGE_MEDIA_ITEMS)
                    )
                }
            }
        }
    }

    // exoplayer controls

    /**
     * Initializes a new [ExoPlayer] instance with a [Player.Listener] attached.
     * Releases any pre-existing player.
     */
    private fun initPlayer() {
        releasePlayer()
        val exoplayer = ExoPlayer.Builder(context).build()
        updatePlayerState(exoplayer.availableCommands)
        exoplayer.addListener(playerListener)
        player = exoplayer
    }

    /**
     * Releases the current [ExoPlayer] instance. Resets [player] to null.
     */
    private fun releasePlayer() {
        player?.let {
            it.release()
            player = null
            updatePlayerState(null)
            Log.d(TAG, "successfully released ExoPlayer")
        }
    }

    /**
     * Loads and prepares the uistate's current video media for playback.
     */
    private fun loadVideo(media: Media) {
        if (media is Media.Video) {
            if (player?.isPlaying == true) {
                player?.stop()
            }
            val mediaItem = MediaItem.fromUri(media.uri)
            val availablePlayerState = playerState.value as? PlayerState.Available

            if (availablePlayerState?.canChangeMediaItem == true) {
                player?.clearMediaItems()
            }
            if (availablePlayerState?.canSetMediaItem == true) {
                player?.setMediaItem(mediaItem)
            }
            player?.prepare()
        }
    }

    // controls exposed to UI
    /**
     * Loads and plays the uiState's current video media.
     * playback of the video is an infinite loop.
     *
     * no-op if the current media is not a video
     */
    fun loadCurrentVideo() {
        viewModelScope.launch {
            val currentMedia = loadedMediaFlow.value.second
            if (currentMedia is Media.Video) {
                player?.let {
                    loadVideo(currentMedia)
                    it.repeatMode = ExoPlayer.REPEAT_MODE_ONE
                    if ((playerState.value as? PlayerState.Available)?.canPlayPause == true) {
                        it.playWhenReady = true
                    }
                }
            }
        }
    }

    /**
     * Saves the current media to the MediaStore.
     */
    fun saveCurrentMedia() {
        viewModelScope.launch {
            currentMediaDescriptor?.let {
                saveMedia(it)
            }
        }
    }

    /**
     * Deletes the shown item. FilmMaster: the viewer stays open on the next older item (or the
     * next newer one at the end of the list); [onNoneLeft] runs only when nothing is left to show.
     */
    fun deleteCurrentMedia(onNoneLeft: () -> Unit = {}) {
        viewModelScope.launch {
            currentMediaDescriptor?.let { deleted ->
                val list = capturedMediaList.value
                val index = list.indexOfFirst { it.uri == deleted.uri }
                if (!deleteMedia(mediaDescriptor = deleted)) return@launch
                val remaining = list.filterNot { it.uri == deleted.uri }
                capturedMediaList.value = remaining
                val next = if (index < 0) {
                    null
                } else {
                    remaining.getOrNull(index) ?: remaining.lastOrNull()
                }
                if (next == null) {
                    onNoneLeft()
                } else {
                    isDeletingOrDeleted.set(false)
                    player?.pause()
                    hasBrowsed = true
                    pendingBrowseUri = next.uri
                    mediaRepository.setCurrentMedia(next)
                }
            }
        }
    }

    // private functions
    /**
     * saves the given media
     */

    private suspend fun saveMedia(mediaDescriptor: MediaDescriptor.Content) {
        val cookieInt = snackBarController.incrementAndGetSnackBarCount()
        val cookie = "MediaSave-$cookieInt"
        val result: Uri?
        try {
            result = mediaRepository.saveToMediaStore(
                mediaDescriptor,
                null
            )
            if (result != null) {
                val stringResource = when (mediaDescriptor) {
                    is MediaDescriptor.Content.Image ->
                        R.string.snackbar_save_image_success

                    is MediaDescriptor.Content.Video ->
                        R.string.snackbar_save_video_success
                }

                snackBarController.addSnackBarData(
                    SnackbarData(
                        cookie = cookie,
                        stringResource = stringResource,
                        withDismissAction = true,
                        isError = false
                    )
                )
            } else {
                // potential custom behavior for null
                Log.e(TAG, "null saved media Uri without exception")

                val stringResource = when (mediaDescriptor) {
                    is MediaDescriptor.Content.Image ->
                        R.string.snackbar_save_image_failure

                    is MediaDescriptor.Content.Video ->
                        R.string.snackbar_save_video_failure
                }

                snackBarController.addSnackBarData(
                    SnackbarData(
                        cookie = cookie,
                        stringResource = stringResource,
                        withDismissAction = true,
                        isError = true
                    )
                )
            }
        } catch (e: Exception) {
            // todo: custom message depending on failure reason
            val stringResource = when (mediaDescriptor) {
                is MediaDescriptor.Content.Image ->
                    R.string.snackbar_save_image_failure

                is MediaDescriptor.Content.Video ->
                    R.string.snackbar_save_video_failure
            }

            snackBarController.addSnackBarData(
                SnackbarData(
                    cookie = cookie,
                    stringResource = stringResource,
                    withDismissAction = true,
                    isError = true
                )
            )
        }
    }

    /**
     * Deletes the given media.
     *
     * @param mediaDescriptor the [MediaDescriptor] of the media to be deleted.
     */
    private suspend fun deleteMedia(mediaDescriptor: MediaDescriptor.Content): Boolean {
        if (!isDeletingOrDeleted.compareAndSet(false, true)) {
            return false
        }
        val result = try {
            mediaRepository.deleteMedia(mediaDescriptor)
        } catch (e: Exception) {
            false
        }
        if (!result) {
            isDeletingOrDeleted.set(false)
            val cookieInt = snackBarController.incrementAndGetSnackBarCount()
            val cookie = "MediaDelete-$cookieInt"
            snackBarController.addSnackBarData(
                SnackbarData(
                    cookie = cookie,
                    stringResource = when (mediaDescriptor) {
                        is MediaDescriptor.Content.Image ->
                            R.string.snackbar_delete_image_failure

                        is MediaDescriptor.Content.Video ->
                            R.string.snackbar_delete_video_failure
                    },
                    isError = true,
                    withDismissAction = true
                )
            )
        }
        return result
    }

    /**
     * Sends a [ShareMedia] event to the UI to initiate sharing of the currently loaded media.
     * no-op if no media is currently loaded
     */
    fun onShareCurrentMedia() {
        currentMediaDescriptor?.let { content ->
            viewModelScope.launch {
                _uiEvents.send(PostCaptureEvent.ShareMedia(content))
            }
        }
    }
}

/** FilmMaster: a loaded item and how to show it. */
internal data class ShownMedia(val descriptor: MediaDescriptor, val viewer: MediaViewerUiState) {
    val uri: Uri? get() = (descriptor as? MediaDescriptor.Content)?.uri
}

sealed interface PlayerState {
    data object Unavailable : PlayerState
    data class Available(
        val canPrepare: Boolean = false,
        val canPlayPause: Boolean = false,
        val canSetMediaItem: Boolean = false,
        val canChangeMediaItem: Boolean = false
    ) : PlayerState
}
