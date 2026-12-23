# How access works

- Connections are encrypted with TLS 1.3. The TV makes its own key and announces its fingerprint on the network, so an app can check that it reached the right TV.
- FCast has no way for the TV to check who an app is. So the first time a device sends something, Plonk asks on the TV. **Not now** is selected first, and the request ends after 60 seconds.
- An allowed device is remembered by its address, name and app. If your router gives it a new address, Plonk asks again. Another device on your network could imitate all three, so this keeps out accidents and guests, not a determined attacker.
- **Block** covers a device's whole address.
- To forget a device, open Plonk and choose **Devices**.
- Plonk listens on TCP port 46899, over IPv4 only. Don't forward that port from the internet.
- Videos are fetched directly from the link. If the link is plain HTTP, the video isn't encrypted on your network.
