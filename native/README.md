# Native C++20 core

Nova's portable C++20 policy core exposes a stable, versioned C ABI and is linked into Android through app/src/main/cpp/nova_jni.cpp. Rust remains only as the host-side Phase 2 parity oracle.

The native core owns navigation/handoff behavior and deterministic Guest Tor route admission, destination-site key validation, and generation invalidation policy. Android/JVM adapters retain GeckoView callbacks, service binding, socket lifecycle, HTTP/SOCKS transport, and platform cryptography (HMAC-SHA256 and RSA/AES session bootstrap). This avoids duplicating Android lifecycle and cryptographic-provider behavior in native code.

Host tests: cmake -S native -B build/native -DCMAKE_BUILD_TYPE=Release -DBUILD_TESTING=ON && cmake --build build/native --parallel && ctest --test-dir build/native --output-on-failure
