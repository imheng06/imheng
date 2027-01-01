# Focus Lens

Android app that blurs or flattens the map in Mobile Legends footage and keeps heroes, minions, monsters, turrets, effects and the game UI sharp.

**Status: work in progress.** The trained model (`app/src/main/assets/seg.tflite`) is not in the repository yet, so the app builds but cannot run the effect.

- It works on recorded videos, on screenshots, and live into a recording through Android's own screen capture (MediaProjection).
- It never draws over the game, changes game files, sends touches or touches the network.
- Pipeline: frame, 448x208 network input, 8-bit MobileNetV3 segmentation, mask that follows the camera, edge snapping, background-only blur on the GPU.

Build: `gradle :app:assembleDebug`. Logic tests: `gradle :app:testDebugUnitTest`.

`training/` renders labelled scenes from CC0 models (KayKit, Kenney, Quaternius, through the npm packages `@nice2dev/assets-3d-games` and `@netforge/asset-library-files`) and trains the network. No game assets are used.
