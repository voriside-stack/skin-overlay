SKIN OVERLAY  (Minecraft 1.21.11, Fabric, client side only)

BUILD
1. Install Java 21 (Temurin JDK 21 from https://adoptium.net) if you have not.
2. Double-click build.bat and wait (first run downloads a lot, 5-10 min).
3. Take build\libs\skin-overlay-1.0.0.jar and put it in .minecraft\mods
   (Fabric Loader for 1.21.11 required. Fabric API is NOT needed.)

USE
1. Launch the game once. A folder  .minecraft\skin_overlays  is created.
2. Drop PNG files in it. Each PNG must be 64x64 and use the normal Minecraft
   skin layout (like a skin file) with transparent pixels where nothing
   should be drawn. See example_overlays\sprite_green.png.
3. In game it applies within a second. Edit/add/delete the PNG and it updates
   live. Delete the PNG to take it off. Multiple PNGs stack in A-Z order.

NOTES
- Only YOU see it (client side). You need your normal online skin loaded;
  the default Steve/Alex skin is not supported.
- Look at yourself in F5 (third person) to see it.
