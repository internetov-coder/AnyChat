# Preview builds are minified. Keep Android entry points and the JNI bridge.
-keep class com.anychat.app.nativeui.MainActivity { *; }
-keep class com.anychat.app.nativeui.assistant.** { *; }
-keep class com.anychat.app.nativeui.tasks.** { *; }
-keep class com.anychat.app.nativeui.StopResponseReceiver { *; }
-keep class com.anychat.app.nativeui.AnyChatTileService { *; }
-keep class com.anychat.app.nativeui.FloatingAssistantService { *; }

-keepclasseswithmembernames class * {
    native <methods>;
}

-keep class com.anychat.app.nativeui.data.** { *; }
-keep class com.anychat.app.nativeui.agent.AgentDatabase { *; }
-keep class com.anychat.app.nativeui.agent.AgentPreferences { *; }
-keep class com.anychat.app.nativeui.agent.Skill { *; }
-keep class com.anychat.app.nativeui.agent.McpServer { *; }
-keep class com.anychat.app.nativeui.agent.AgentStep { *; }
-keep class com.anychat.app.nativeui.agent.FileRevision { *; }
-keep class com.anychat.app.nativeui.tasks.TaskDatabase { *; }
-keep class com.anychat.app.nativeui.tasks.ScheduledTask { *; }

-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
