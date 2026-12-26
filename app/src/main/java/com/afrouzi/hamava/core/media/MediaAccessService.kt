/*
 * Copyright (c) 2026 Mostafa Afrouzi
 * Licensed under the Apache License 2.0
 * https://github.com/mostafaafrouzi/HamAva
 */

package com.afrouzi.hamava.core.media

import android.service.notification.NotificationListenerService

/**
 * Android lets an app read the position of other players only if it is a notification listener.
 * This one is empty: it reads no notification, and the manifest asks Android not to send any.
 */
class MediaAccessService : NotificationListenerService()
