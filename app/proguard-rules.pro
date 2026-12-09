# A ponte JavaScript do player incorporado precisa manter os métodos anotados.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
