package com.opensourcebhaiya.otpsync.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.opensourcebhaiya.otpsync.data.OtpRepository
import com.opensourcebhaiya.otpsync.data.OtpEntity
import com.opensourcebhaiya.otpsync.data.SettingsManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

import android.content.Context
import android.content.ClipboardManager
import android.content.ClipData
import android.widget.Toast

// Represents the different states the UI can be in
sealed class OtpUiState {
    object SetupRequired : OtpUiState()
    object Loading : OtpUiState()
    object Empty : OtpUiState()
    data class Success(val otp: OtpEntity) : OtpUiState()
    data class Error(val message: String) : OtpUiState()
}

class OtpViewModel(
    private val context: Context,
    private val repository: OtpRepository,
    private val settingsManager: SettingsManager
) : ViewModel() {

    private val _uiState = MutableStateFlow<OtpUiState>(OtpUiState.Loading)
    val uiState: StateFlow<OtpUiState> = _uiState.asStateFlow()

    private val _lastScanTime = MutableStateFlow<Long>(0)
    val lastScanTime: StateFlow<Long> = _lastScanTime.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    init {
        checkSetupAndLoad()
        observeLatestOtp()
    }
    
    private fun observeLatestOtp() {
        viewModelScope.launch {
            try {
                repository.getLatestOtpFlow().collect { otp ->
                    if (otp != null) {
                        _uiState.value = OtpUiState.Success(otp)
                    } else if (settingsManager.isConfigured()) {
                        _uiState.value = OtpUiState.Empty
                    } else {
                        _uiState.value = OtpUiState.SetupRequired
                    }
                }
            } catch (e: Exception) {
                val lang = settingsManager.getAppLanguage()
                _uiState.value = OtpUiState.Error(e.message ?: com.opensourcebhaiya.otpsync.data.AppStrings.get("oops_error", lang))
            }
        }
    }
    
    fun checkSetupAndLoad() {
        if (!settingsManager.isConfigured()) {
            _uiState.value = OtpUiState.SetupRequired
        } else {
            loadInitialData()
        }
    }

    private fun loadInitialData() {
        if (_isSyncing.value) return
        viewModelScope.launch {
            if (settingsManager.isSyncEnabled()) {
                fetchOtps()
            }
        }
    }

    fun fetchOtps() {
        if (_isSyncing.value) return
        viewModelScope.launch {
            _isSyncing.value = true
            try {
                val latest = repository.fetchLatestOtp()
                _lastScanTime.value = System.currentTimeMillis()
                if (latest != null) {
                    _uiState.value = OtpUiState.Success(latest)
                } else if (_uiState.value is OtpUiState.Loading || _uiState.value is OtpUiState.Error || _uiState.value is OtpUiState.SetupRequired) {
                    _uiState.value = if (settingsManager.isConfigured()) OtpUiState.Empty else OtpUiState.SetupRequired
                }
            } catch (e: Exception) {
                val lang = settingsManager.getAppLanguage()
                _uiState.value = OtpUiState.Error(e.message ?: com.opensourcebhaiya.otpsync.data.AppStrings.get("oops_error", lang))
            } finally {
                _isSyncing.value = false
            }
        }
    }

    /**
     * Factory needed to inject the repository and settings manager into the ViewModel.
     */
    class Factory(
        private val context: Context,
        private val repository: OtpRepository,
        private val settingsManager: SettingsManager
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(OtpViewModel::class.java)) {
                return OtpViewModel(context, repository, settingsManager) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class")
        }
    }
}
