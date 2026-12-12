# AAudio de la Sonda: abre streams para ver qué concede el sistema. Solo escribe silencio.
cmake_minimum_required(VERSION 3.22)
project(sonda_aaudio CXX)

add_library(sonda_aaudio SHARED sonda_aaudio.cpp)
target_link_libraries(sonda_aaudio aaudio log)
