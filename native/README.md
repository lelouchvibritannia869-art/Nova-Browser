# Native bridge layer

This is the C++ integration boundary for native engine and operating-system adapters.
Shared policy lives in Rust under crates/nova-core and exposes a narrow C ABI in
crates/nova-core/include/nova_core.h. Platform builds will link the Rust library for
their target triple. No additional rendering engine is bundled here yet.
