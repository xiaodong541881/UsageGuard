cmake_minimum_required(VERSION 3.22.1)
project(usageguard_shell LANGUAGES C)

add_executable(usageguard_shell usageguard_shell.c)
# PackageManager extracts executable files from the APK's lib/<abi>/ entries.
set_target_properties(usageguard_shell PROPERTIES OUTPUT_NAME libusageguard_shell.so)
target_compile_options(usageguard_shell PRIVATE -Wall -Wextra -Werror)