# Le moteur d'assemblage. Sur le téléphone : une bibliothèque appelée par Fusion.kt. Sur un ordinateur : ses tests, et un outil
# qui développe une rafale depuis la ligne de commande.
cmake_minimum_required(VERSION 3.22.1)
project(camera_fusion CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
if(NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Release)
endif()

find_package(Threads REQUIRED)

add_library(fusion STATIC
    fusion/align.cpp
    fusion/clean.cpp
    fusion/crew.cpp
    fusion/demosaic.cpp
    fusion/filters.cpp
    fusion/frame.cpp
    fusion/grain.cpp
    fusion/merge.cpp
    fusion/photo.cpp
    fusion/render.cpp
    fusion/roll.cpp)
target_include_directories(fusion PUBLIC .)
target_link_libraries(fusion PUBLIC Threads::Threads)
# Même en version de mise au point : sans optimisation, une photo prendrait une minute.
target_compile_options(fusion PRIVATE -O3 -Wall -Wextra -Werror -fno-math-errno)
set_target_properties(fusion PROPERTIES POSITION_INDEPENDENT_CODE ON CXX_VISIBILITY_PRESET hidden)

if(ANDROID)
    add_library(camera_fusion SHARED bridge.cpp)
    target_compile_options(camera_fusion PRIVATE -Wall -Wextra -Werror)
    set_target_properties(camera_fusion PROPERTIES CXX_VISIBILITY_PRESET hidden)
    target_link_libraries(camera_fusion PRIVATE fusion jnigraphics)
else()
    enable_testing()
    add_executable(fusion_test ../../test/cpp/fusion_test.cpp)
    target_link_libraries(fusion_test PRIVATE fusion)
    add_test(NAME fusion COMMAND fusion_test)

    add_executable(develop_burst tools/develop_burst.cpp)
    target_link_libraries(develop_burst PRIVATE fusion)
endif()
