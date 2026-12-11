cmake_minimum_required(VERSION 3.22.1)
project("openmaus_pty" C)

add_library(openmaus_pty SHARED pty_jni.c)

target_link_options(openmaus_pty PRIVATE
    "-Wl,--gc-sections"
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
)

find_library(log-lib log)
target_link_libraries(openmaus_pty ${log-lib})
