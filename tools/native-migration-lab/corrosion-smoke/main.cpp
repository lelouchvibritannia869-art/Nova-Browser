#include <cstdint>
#include <iostream>

extern "C" std::int32_t rust_calls_cpp(std::int32_t left, std::int32_t right);

int main() {
    const auto result = rust_calls_cpp(19, 23);
    if (result != 42) {
        std::cerr << "unexpected CXX/Corrosion result: " << result << '\\n';
        return 1;
    }
    std::cout << "CXX + Corrosion smoke test passed: " << result << '\\n';
    return 0;
}
