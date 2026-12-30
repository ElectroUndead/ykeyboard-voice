# Extensions are called by name from patched bytecode, so nothing is renamed or removed from
# YKeyboard Voice's own classes. Unused library code is stripped.
-dontobfuscate
-dontoptimize
-keepattributes *
-keep class dev.electroundead.ykeyboardvoice.** {
  *;
}
-keep class dev.electroundead.gboardvoice.** {
  *;
}
-dontwarn java.lang.reflect.AnnotatedType
-dontwarn javax.lang.model.element.Modifier
