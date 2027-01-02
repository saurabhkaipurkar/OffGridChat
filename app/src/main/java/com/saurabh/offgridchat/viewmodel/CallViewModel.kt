package com.saurabh.offgridchat.viewmodel

import androidx.lifecycle.ViewModel
import com.saurabh.offgridchat.call.CallManager
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class CallViewModel @Inject constructor(private val calls: CallManager) : ViewModel() {
    /** Returns false when a call is already going on. */
    fun call(nodeId: String, name: String): Boolean = calls.call(nodeId, name)
}
