package com.aqstr.app.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class AqstrMessagingService : FirebaseMessagingService() {
    // Only called for notification messages while the app is in the foreground (or for data-only messages)
    override fun onMessageReceived(message: RemoteMessage) {
        if (!Push.isEnabled(this)) return
        val n = message.notification
        if (n == null && message.data.isEmpty()) return
        val id = (message.data["taskId"] ?: message.messageId ?: System.currentTimeMillis().toString()).hashCode()
        Push.show(this, id, n?.title ?: message.data["title"], n?.body ?: message.data["body"], message.data)
    }
}
