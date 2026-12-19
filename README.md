# Frost
Native, local BLE controller for Ranbing X8 firmware 1.3.

## Alpha hardware test
Disconnect WeChat before scanning. Select the X8 and wait for real telemetry.
Test Eco, power, lighting, Standard, Balanced, AI target, then Overclock with suitable power supply and airflow. Never use a wet cooler on a phone.
Overclock sends only the observed official firmware command; no firmware modification. One tap selects Overclock. The voltage slider selects the four captured preset commands (5/9/12/14 V nominal). AI manages voltage; no arbitrary-voltage command is assumed.
A stale or absent status disables commands. Disconnect/reconnect never replays control commands.
The status mode label is inferred from the raw mode and reported voltage setpoint; compare against the official app during QC.
Custom RGB effects, firmware updates and in-app automated OTA are not yet implemented. Release downloads open the GitHub Releases page.
Package com.takahide26.frost; preserve key and increase versionCode for all updates.
BLE remains linked while the Activity is alive; no foreground service yet.

## Protocol
Service FFE0, write-no-response FFE3, notify FFE4; enable CCCD.
Packet AA | op | command uint16 LE | length uint16 LE | payload | CRC16/MODBUS LE (op through payload) | BB.
Status poll op 1 command FFFF, ~2.8 s normally; immediate post-write refresh and two 1.6 s intervals after controls. Config request op 2 command FFFF with zero-length payload, as observed.
Telemetry 62 bytes incl envelope, float32 LE. Offsets from start: cold 7, hot 11, input 15, output 19, watts 24, amps 28, target 39, setpoint 43. Flags from the official capture: light 32, AI 38 (1 when enabled, stays set while regulating and changing target), power 48. Byte 36 is not the AI flag. AI overrides the raw preset byte at offset 23.
The mode label for overclock is derived from raw mode 3 and reported setpoint >=13.5 V and actual output >=13 V. Confirm on hardware.
Captured command vectors tested in tests/ProtocolTest.java. No raw capture, MAC address, bugreport or credentials are committed.

## Build
GitHub Actions workflow_dispatch, signed with persistent secrets; run setup-signing.sh first.
