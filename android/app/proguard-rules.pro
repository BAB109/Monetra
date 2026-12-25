# ExpenseFlow ProGuard / R8 rules
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

-keep class net.sqlcipher.** { *; }
-keep class net.zetetic.** { *; }
