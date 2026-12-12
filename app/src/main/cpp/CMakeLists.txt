cmake_minimum_required(VERSION 3.22.1)
project("openchat_credentials")

add_library(
    openchat_credentials
    SHARED
    openchat_credential_manager.cpp
)

find_library(
    log-lib
    log
)

target_link_libraries(
    openchat_credentials
    ${log-lib}
)
