@file:OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)

package com.nuvio.app.music.next.compat

import kotlin.native.HidesFromObjC

/**
 * Keeps the Android/JVM compatibility shims used by the ported Music code out of the public
 * Objective-C/Swift framework header, so names like Date, URL, Context or Environment never shadow
 * Foundation or SwiftUI types in the iOS app.
 */
@HidesFromObjC
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
@Retention(AnnotationRetention.BINARY)
annotation class HideFromSwift
