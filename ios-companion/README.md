# GhostDive iPhone Companion (PWA + Apple Shortcuts)

Apple blocks third-party iOS apps from tapping inside other iOS apps, so **GhostDive iPhone Companion** gives iPhone users full **Mesh Remote** control over their **Windows / macOS / Linux GhostDive Desktop** at **₹0** (no App Store fee required):

1. Open `ios-companion/index.html` in Safari (via GitHub Pages or local LAN) → tap **Share → Add to Home Screen**.
2. Enter your Laptop's LAN IP (`192.168.x.x:8765`) and 6-character **Pair Token**.
3. **Siri Shortcut (Optional):** Create an Apple Shortcut using **Get Contents of URL** → `POST http://<LAN_IP>:8765/run` with header `X-GhostDive-Token: <TOKEN>` and JSON body `{"goal": "<Dictated Text>"}` to drive your laptop with *"Hey Siri, GhostDive..."*!
