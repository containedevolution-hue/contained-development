# CD

Contained Development (CD) is a free Android app in the Contained Evolution family that prepares a downloaded model on your phone and sends it over your home Wi-Fi to a Flashforge Adventurer 5M Pro.

[Download CD for Android](https://github.com/containedevolution-hue/contained-development/releases/latest). Choose the CD Android package from the release assets. This release targets 64-bit ARM Android phones running Android 10 or newer. The first hardware walkthrough is targeted at the Samsung Galaxy S24 Ultra.

CD opens on project history. Open an STL, 3MF, or ZIP or choose a previous upload. Android can also share a model directly to CD. A chosen model folder can be a subfolder such as “3D Prints” inside Downloads. Projects use millimeters and the Adventurer 5M Pro’s 220 mm build volume.

Prepare lets you select a part and resize it, rotate around an axis in degrees, or choose an outside face to lay flat. CD keeps a project copy of orientation and size changes. The top-left step orb contains nozzle, filament, wall count, infill, layer height, brim width, and automatic support settings. Empty numeric fields use the nozzle and material profile. Preview shows the prepared layers, estimated print time, and support result. Support paths are teal. Prepare returns to editing. History closes the workspace view.

Devices shows the printer picture, serial number and status. Select the printer to configure its connection, view the live chamber camera or request cancellation of an active print. Pair the printer in LAN-only mode with its access code. If discovery misses the printer, enter the address and serial number from its screen. An uncertain transfer stays pending until the printer reports the job or you check its screen and clear it.

## Build

Install Git, Python 3.11 or newer, Node.js with npm, JDK 17, and Android SDK platform 35 with build tools 35.0.0. Set ANDROID_HOME to the SDK directory and put the Java tools on PATH.

```sh
git clone --recurse-submodules https://github.com/containedevolution-hue/contained-development.git
cd contained-development
npm ci
```

Create your own Android signing keystore with keytool. Set CD_KEYSTORE to its path and CD_STORE_PASSWORD to its password. Use the same password for the private key. Then run:

```sh
python scripts/build.py
```

The signed download is `build/CD-0.1.6.apk`. The build checks the upstream Android package against its pinned SHA-256 digest and extracts the three unmodified native slicer libraries. The matching engine sources, Android native build definitions, dependency scripts, and Flashforge profiles are pinned in the MobileSlicer submodule. CD builds its own application, preview, and printer connection from source. Upstream native-build instructions are in the submodule. [MobileSlicer release source](https://github.com/MobileSlicerApp/MobileSlicer/tree/ac55c48fe87b2e8957e89a90412d0784522da446).

CD is distributed under the GNU Affero General Public License, version 3. See [LICENSE](LICENSE) and [third-party notices](THIRD_PARTY_NOTICES.md).

