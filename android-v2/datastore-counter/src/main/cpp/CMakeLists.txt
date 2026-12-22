cmake_minimum_required(VERSION 3.22.1)
project(datastore_shared_counter LANGUAGES CXX)

# Unmodified AndroidX DataStore 1.2.0 sources; see ../../../UPSTREAM.md.
add_library(datastore_shared_counter SHARED
    upstream/shared/shared_counter.cc
    upstream/jni/androidx_datastore_core_SharedCounter.cc)
target_compile_features(datastore_shared_counter PRIVATE cxx_std_17)
target_compile_options(datastore_shared_counter PRIVATE -Wall -Werror -fstack-protector-strong)
# Both flags are explicit so max-page alignment cannot mask a smaller common page size.
target_link_options(datastore_shared_counter PRIVATE
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
    "-Wl,-z,relro"
    "-Wl,-z,now")
