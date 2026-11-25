# Every app that uses the kit gets these rules in its release build.

# firebase-ai-ondevice finds a typed answer's generated class by name: Class.forName(<answer class> + "_MlKitCompanion").
# R8 keeps the companion's name but renamed the answer class (Chalk Ticket: ReadAnswer to hk3), so every typed device
# read threw in the release build only. Keep the name of each class that has a companion.
-if class **_MlKitCompanion
-keepnames class <1>
