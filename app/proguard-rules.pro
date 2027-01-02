
# ML Kit GenAI structured output: the @Generable answer classes and their KSP-generated schema
# providers are found and filled by reflection (release builds, once minify is on).
-keep @com.google.mlkit.genai.schema.annotations.Generable class * { *; }
-keep class **_GeneratedProvider { *; }

# ML Kit starts its parts by reflection, from a constructor its own rule no longer keeps (AGP 9's
# strict mode: a kept class doesn't keep its constructor). Without it, reading photos fails and
# Gemini Nano looks missing on every phone, and only in release builds.
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    void <init>();
}
