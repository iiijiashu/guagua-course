# AndroidX, Room, Compose, Glance, and kotlinx.serialization publish their own
# consumer rules. Keep source and line information so release crash reports stay
# actionable while allowing R8 to optimize application code.
-keepattributes SourceFile,LineNumberTable,Signature,*Annotation*,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile

# Navigation Compose resolves every type-safe route serializer while building the graph.
# R8 8.x can otherwise remove serializer() from unused-at-start data objects.
-keep class com.example.npucourse.ui.navigation.Screen { *; }
-keep class com.example.npucourse.ui.navigation.Screen$** { *; }
