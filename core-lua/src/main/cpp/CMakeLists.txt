cmake_minimum_required(VERSION 3.22.1)
project(likha_lua C)

set(CMAKE_C_STANDARD 99)
set(CMAKE_C_STANDARD_REQUIRED ON)

set(LUA_SOURCES
        lua/lapi.c lua/lauxlib.c lua/lbaselib.c lua/lbitlib.c lua/lcode.c
        lua/lcorolib.c lua/lctype.c lua/ldblib.c lua/ldebug.c lua/ldo.c
        lua/ldump.c lua/lfunc.c lua/lgc.c lua/linit.c lua/liolib.c
        lua/llex.c lua/lmathlib.c lua/lmem.c lua/loadlib.c lua/lobject.c
        lua/lopcodes.c lua/loslib.c lua/lparser.c lua/lstate.c lua/lstring.c
        lua/lstrlib.c lua/ltable.c lua/ltablib.c lua/ltm.c lua/lundump.c
        lua/lutf8lib.c lua/lvm.c lua/lzio.c)

add_library(likha_lua STATIC ${LUA_SOURCES})
target_include_directories(likha_lua PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/lua)
target_compile_definitions(likha_lua PRIVATE LUA_USE_POSIX LUA_USE_DLOPEN)
target_compile_options(likha_lua PRIVATE -O2 -fvisibility=hidden -Wno-unused-parameter -Wno-sign-compare)

add_library(luajava SHARED luajava/luajava.c)
target_include_directories(luajava PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/lua ${CMAKE_CURRENT_SOURCE_DIR}/luajava)
target_compile_options(luajava PRIVATE -O2 -std=c99 -Wno-pointer-to-int-cast -Wno-int-to-pointer-cast -Wno-unused-parameter)
target_link_libraries(luajava likha_lua log dl)
# 16 KB page-size compatible ELF segments for Android 15+ arm64 devices.
target_link_options(luajava PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,--gc-sections")
