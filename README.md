# CD

Contained Development is a free Android app that prepares a downloaded model on your phone and sends it over your home Wi-Fi to a Flashforge Adventurer 5M Pro.

[Download CD for Android](https://github.com/containedevolution-hue/contained-development/releases/latest). Choose the CD Android package from the release assets. This release targets 64-bit ARM Android phones running Android 10 or newer. The first hardware walkthrough is targeted at the Samsung Galaxy S24 Ultra.

Open an STL, 3MF, or ZIP from Downloads or share the downloaded file with CD. You can also choose a folder of models. On Android 11 and later, create a subfolder such as “3D Prints” to give CD ongoing access to a folder inside Downloads. CD shows model geometry in millimeters on the 220 mm square build plate. A 3MF is imported as geometry, including its part placements. The first version places that geometry together on one plate. Select the model and use Resize to set one dimension in millimeters and scale the others proportionally.

Choose the nozzle installed and the filament loaded. Prepare print runs the slicer on your phone. Tap a part to select it and see its X, Y, and Z dimensions in millimeters. The solid stays on the plate after preparation. Choose View layers and drag the slider to see the print build up through each layer. Tap the printer button to search Wi-Fi, choose your 5M Pro, and pair in LAN-only mode with its access code and tap Print. If discovery misses the printer, enter the address and serial number from its screen. A transfer with an uncertain outcome remains pending until the printer reports the job or you check the printer and clear it. Pairing is private to the app on this phone.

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

The signed download is `build/CD-0.1.3.apk`. The build checks the upstream Android package against its pinned SHA-256 digest and extracts the three unmodified native slicer libraries. The matching engine sources, Android native build definitions, dependency scripts, and Flashforge profiles are pinned in the MobileSlicer submodule. CD builds its own application, preview, and printer connection from source. Upstream native-build instructions are in the submodule. [MobileSlicer release source](https://github.com/MobileSlicerApp/MobileSlicer/tree/ac55c48fe87b2e8957e89a90412d0784522da446).

CD is distributed under the GNU Affero General Public License, version 3. See [LICENSE](LICENSE) and [third-party notices](THIRD_PARTY_NOTICES.md).

