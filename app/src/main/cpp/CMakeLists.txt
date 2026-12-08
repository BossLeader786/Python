cmake_minimum_required(VERSION 3.22.1)
project(python_ide LANGUAGES C CXX)
set(RUNTIME "${CMAKE_CURRENT_SOURCE_DIR}/../../../../runtime")
add_library(cpython SHARED IMPORTED)
set_target_properties(cpython PROPERTIES IMPORTED_LOCATION "${RUNTIME}/jniLibs/${ANDROID_ABI}/libpython3.15.so")

add_executable(python_cli python_cli.c)
target_include_directories(python_cli PRIVATE "${RUNTIME}/include/python3.15")
target_link_libraries(python_cli PRIVATE cpython)

add_library(python_exec SHARED packaging.c)
target_link_libraries(python_exec PRIVATE cpython)
# Android installs executable ELF files in an APK's native library slot
# when named lib*.so. The executable must be in the read-only install location.
add_dependencies(python_exec python_cli)
set_property(TARGET python_exec APPEND PROPERTY LINK_DEPENDS "$<TARGET_FILE:python_cli>")
add_custom_command(TARGET python_exec POST_BUILD
    COMMAND ${CMAKE_COMMAND} -E copy "$<TARGET_FILE:python_cli>" "$<TARGET_FILE:python_exec>")

add_library(pty SHARED pty.cpp)
