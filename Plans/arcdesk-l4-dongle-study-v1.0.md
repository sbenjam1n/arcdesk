# ArcDesk L4 Head-Tracking Dongle: Design Study (S14)

Version: 1.0, 2026-12-27
Status: Paper study. Nothing is built or ordered.
For: execution plan task 6.5 (`Plans/arcdesk-android-execution-plan-v1.51.md`); index section 26.2 (L4), risk R13, decision D13 (`Plans/arcdesk-android-implementation-v1.41.md`).

## 1. Summary

- **What it is:** a small board in the cable between the phone and the glasses. It passes the video through untouched, takes the glasses' USB 2.0 pair, reads their motion sensor with a microcontroller, and sends the samples to the phone over Bluetooth LE.
- **Why it would be needed:** it is the one rung that still works when the phone carries video but no USB data (F1). It works on any host that drives the glasses, phones without ArcDesk's USB driver included.
- **Feasibility:** it looks feasible.
  - A straight passthrough needs no mux, redriver or PD controller: the phone and the glasses still negotiate DisplayPort Alt Mode between themselves.
  - The microcontrollers named in the index can read the glasses at full speed.
  - The phone side would be the same Bluetooth client as the L5 add-on.
- **The risks:**
  - The four high-speed pairs through a hand-made board (R13).
  - Whether the glasses' sensor runs at full speed: a full-speed host is all these microcontrollers have.
  - Whether the phone loses anything else when the glasses' USB is taken away: audio, if it goes over USB.
- **Recommendation:** keep L4 behind D13 (only if L0 to L3 fail and L5 isn't good enough). If it is triggered:
  - Microcontroller: ESP32-S3.
  - Link: Bluetooth LE carrying the existing `.adim` frames.
  - Board: our own 4-layer passthrough board.
  - Order: the gates in section 7, cheapest first. The first gate is an afternoon on a development board and needs no video.

## 2. When L4 is the answer

From index section 26:

| Failure | Does L4 help? | Simpler rungs first |
|---|---|---|
| F1: no USB data while the port carries video | **Yes, and only L4 or the accessories do.** The dongle reads the glasses itself and talks to the phone by radio | L3 (an adapter or dock that passes both), L5, L6 |
| F2: the kernel's HID driver holds the interface | yes | L1, L2 |
| F3: another app holds the glasses | yes | close the other app; L2a |
| F4: the sensor needs another command | no: the dongle meets the same problem, and the fix is the command | send the probe report |
| F5: short or partial reports | yes (the dongle reassembles them) | already handled in the app (5.12) |
| F6: permission problems | yes (no Android USB permission needed) | the permission flow |

L4's advantage over L5 (the clip-on sensor):
- It reads the glasses' own sensor, which is rigidly fixed to the displays. There is nothing to mount and no two-pose alignment.
- It runs at the glasses' rate: 500 Hz on the RayNeo, 1 kHz on XREAL.

Its cost is hardware work on high-speed signals.

## 3. Architecture

```
phone (DP source, USB host)                                         glasses
  USB-C plug ──[ SS lanes ×4, SBU1/2, CC, VBUS, GND: straight through ]── USB-C receptacle
                          │                                       │
                          │ VBUS → 3.3 V LDO → MCU                │ D+/D- (glasses side)
                          │                                       ▼
   D+/D- (phone side) ── not connected, or MCU USB device (CDC)   MCU USB host (full speed)
                                                                  │
                                                     Bluetooth LE ──→ phone
```

- **Passed straight through:**
  - The four SuperSpeed pairs, which carry the DisplayPort lanes.
  - SBU1 and SBU2, which carry the DisplayPort AUX channel.
  - CC (and VCONN), which carries the USB PD messages that enter Alt Mode.
  - VBUS and GND.
- **Why no extra parts:** the board routes the plug's pins to the receptacle's pins one to one. The two ends still see each other's CC, so orientation and Alt Mode entry are negotiated end to end, exactly as through a cable. A mux, redriver or PD controller is needed only by a board that switches or regenerates the lanes, as in TI's reference designs (sources [7], [8]). This one doesn't.
- **Taken:** the glasses-side USB 2.0 pair (D+/D-), wired to the microcontroller's USB host.
  - Under F1, the phone-side pair carries nothing anyway.
  - Otherwise it can go to a second USB port on the microcontroller, as a USB serial (CDC) device (section 5).
- **Power:** the dongle draws from the VBUS the phone already supplies to the glasses. Budget: 0.3 W at most (gate G5).
- **Form:** a plug on one end for the phone, and a receptacle for the glasses' cable. Glasses with a fixed cable plug straight in.

## 4. The passthrough board (R13)

Reference point: the glasses' modes need up to HBR2 or HBR3 on 2 or 4 lanes, 5.4 to 8.1 Gbit/s per lane. For example, 3840×1080 at 120 Hz in side-by-side 3D is about 12 Gbit/s of pixels.

| Option | What it is | For | Against |
|---|---|---|---|
| **A. Our own board** | 4-layer, controlled impedance (85 to 90 Ω differential, as USB 3.x and DP parts specify [6], [7]); plug and receptacle at the two ends, pairs straight with no stubs, matched within each pair; the MCU beside them | The only option built for this; short (about 3 cm), so a passive path is plausible at these rates, as commercial adapters show | SI is our problem: needs an impedance-controlled stack-up from the fab, and possibly 2 revisions |
| B. A pass-through charging adapter for glasses | e.g. the XREAL Hub, which passes Alt Mode video up to 120 Hz while charging [11], or the adapter the user has (Q-6, task 7.6) | Alt Mode passthrough already proven, with power injection | Built around a PD controller; whether its USB 2.0 pair can be reached is unknown; cutting traces makes a one-off prototype, not a design |
| C. Generic USB-C breakouts | all pins to pads, e.g. plug and receptacle breakouts [6] | Cheap, immediate; perfect for D+/D-, CC and VBUS | Not built for the SS pairs: a plug breakout wired to a receptacle breakout will very likely lose the video. **Good for gate G1, which needs no video** |
| D. Active parts | redrivers or muxes (TI TUSB546, TDP2044 [8], Diodes PI3DPX1207B) | Recovers a marginal path | Adds AUX snooping, configuration and power; not needed for a straight passthrough, only if option A fails |

**Recommendation:**
1. Use option C for the bench test (G1).
2. Then option A for the real board (G3).
3. Fall back to D only if A fails after two revisions.

Option B is worth a look during 7.6, while the user's adapter is open anyway.

## 5. Microcontroller

| | **ESP32-S3** | RP2040 + Pico-PIO-USB | RP2350 (Pico 2 W) + Pico-PIO-USB |
|---|---|---|---|
| USB host | in hardware: the USB-OTG controller, **full speed only** (12 Mbit/s) [3], [4]; HID host in ESP-IDF's USB Host Library or TinyUSB [3] | in software on the PIO: full-speed and low-speed host, hubs, several ports [1] | as RP2040 [1], [2] |
| Second USB port (CDC to the phone) | **no:** the OTG controller and USB-Serial-JTAG share one PHY, one at a time, unless an external PHY is added [3], [4] | **yes:** native USB as the device, PIO-USB as the host. The library's `host_hid_to_device_cdc` example is exactly HID in, CDC out [1] | yes, as RP2040 |
| Bluetooth LE | built in (BLE 5) | none (needs another chip) | built in (CYW43439, Bluetooth 5.2) [9]; PIO-USB is reported to conflict with the Pico W radio driver unless TinyUSB starts first [1] |
| Cost of the core | a module costs a few dollars; development boards (e.g. Seeed XIAO ESP32S3) under $10 (estimates, check when ordering) | the chip is under $1; needs a radio for F1 | Pico 2 W board $7 at launch [9] |
| Cost of the host | none (hardware) | a whole PIO block and CPU core 1 are given to USB [1] | the same |

The rate a full-speed host allows: an interrupt endpoint at full speed moves at most one 64-byte packet per 1 ms frame, so 1,000 reports a second. The RayNeo's 500 Hz fits with room to spare. XREAL's 1 kHz uses every frame and has no headroom.

Will the glasses run at full speed?
- A high-speed-capable USB 2.0 device must reset and enumerate at full speed when the bus is full speed [5].
- That doesn't promise that every interface keeps its rate. The sensor's `bInterval` and packet size at full speed are what matter.
- Gate G1 measures it.

**Recommendation: the ESP32-S3.**
- The case only L4 can cover is F1, where only the radio link works. For a radio-only design, the ESP32-S3 is the simplest: a hardware host, a built-in radio, one module, one firmware.
- The RP2350 (Pico 2 W) is the choice only if the CDC link becomes worth having. It also carries the PIO-USB and radio-driver interaction risk.

## 6. The link to the phone: Bluetooth LE or USB serial

| | **Bluetooth LE GATT notifications** | USB serial (CDC) |
|---|---|---|
| Works under F1 | **yes** | no: the phone-side USB pair carries no data |
| Phone side | the same client as L5 (index 27.4: `.adim` frames over GATT) | usb-serial-for-android (MIT, index licence table); needs the MCU's second USB port |
| Throughput needed | `.adim` IMU frames are 34 bytes: 17 KB/s at 500 Hz, 34 KB/s at 1 kHz. With a 247-byte ATT MTU, 7 frames fit in one notification | trivial at 12 Mbit/s |
| Added latency | the connection interval: Android's high priority usually gives 11.25 to 15 ms, but only as a request, and it can drift later [10]. On average about half an interval plus the batching: roughly 6 to 15 ms | about 1 ms |
| Jitter | absorbed: every frame carries the sensor's own timestamp, so `dt` stays exact and only the arrival is late | small |

At 1 kHz over 11.25 to 15 ms intervals, the dongle must send 2 notifications per connection event. Not every Android stack allows that. Alternatives:
- send 500 Hz, averaging pairs of samples;
- pack the samples tighter (for example 16-bit values with a scale), as an `.adim` frame kind added for this.

**Recommendation:** Bluetooth LE, because it is required for F1, and the app needs it for L5 anyway. CDC only as a later option.

## 7. Go / no-go

**Precondition (D13):** 7.1 shows that L0 to L3 fail on the target phones, and L5 isn't good enough (MT-14 isn't met: the screens don't stay anchored with the add-on alone). Without both, L4 stays a study.

Gates, cheapest first. Each must pass before money goes into the next.

| Gate | Test | Go if | No-go if |
|---|---|---|---|
| G1 Full speed | An ESP32-S3 development board as host, the glasses on a USB-C breakout (option C), VBUS from a bench supply or a phone; no video needed. ArcDesk's commands from `RayNeoUsb`/`XrealUsb` | The sensor enumerates and streams at 500 Hz or more (RayNeo) for 10 minutes without gaps | The sensor needs high speed, or streams below 400 Hz |
| G2 Nothing else lost | The glasses' USB descriptors (the probe's device list, 6.1, on the XP8 or the Mac): is there a USB audio interface? Do the buttons or brightness need the phone's USB? | Audio goes over DisplayPort, or there is none; buttons come in the sensor's reports (the dongle forwards them as events) | The glasses' speakers or microphone only work over USB: the dongle would mute them, so it is acceptable only as a tracking-only accessory |
| G3 Video through the board | Option A on the XP8 and one other host, at the glasses' top mode | No dropouts in 30 minutes, at every mode the phone offers without the board | Still failing after 2 board revisions (then option D, or stop) |
| G4 Latency | Over Bluetooth on the XP8, measured with the sample timestamps as the bridge does (5.5) | 15 ms median added or less, against L0 on the same glasses | More than 25 ms median, or gaps over 50 ms more than once a minute |
| G5 Power | Current from VBUS while streaming | 0.3 W or less, and the phone still powers the glasses | The phone browns out or limits the glasses |
| G6 Cost | Bill of materials at 100 units | $15 or less | More than $25 |

## 8. Parts cost (estimates, December 2026; check when ordering)

| Part | Prototype (1 to 5 boards) | At 100 units |
|---|---|---|
| ESP32-S3 module (or a XIAO ESP32S3 board for G1) | $3 to $4 (board: under $10) | $2.5 to $3.5 |
| USB-C plug, 24 pins | $1 to $2 | $0.6 to $1 |
| USB-C receptacle, 24 pins | $0.5 to $1.5 | $0.3 to $0.8 |
| 3.3 V LDO and passives | $0.5 | $0.3 |
| 4-layer controlled-impedance PCB | $20 to $40 for 5 boards, plus assembly | $1 to $2 |
| Enclosure (3D printed, later moulded) | $1 | $0.5 to $1 |
| **Total** | **about $10 to $20 a unit, plus about $30 to $60 a revision** | **about $6 to $10** |

For G1: a XIAO ESP32S3 or similar and a USB-C breakout, about $15. For comparison, L5's board (XIAO nRF52840 Sense, task 6.2) costs about as much as a whole L4 prototype.

## 9. Open questions

1. Do the glasses' sensors stream at full speed (G1)? Nothing in our data says either way: the RayNeo's recorded descriptor details are its vendor HID interface only.
2. ~~Does the glasses' audio use USB or DisplayPort (G2)? The probe's device list answers this the first time it runs with the glasses on the XP8 (7.1).~~ **[2026-12-28, execution plan v1.48]** DisplayPort. On the XP8 the glasses' only USB interface is the sensor's HID (interface 0), and their audio plays as HDMI audio. Music played clean while the sensor streamed at 500/s. So G2's audio part passes. Any buttons sent over USB come in on that same HID interface; that wasn't checked. See `Plans/hardware/xp8-rayneo-2026-12-28.md`.
3. Can the user's pass-through charging adapter (Q-6, 7.6) be a starting point (option B)?
4. What connection interval does the XP8 (Android 10) actually give? Measure it during the L5 work (6.2 and 6.3); the same client serves L4.

## 10. Sources

1. [sekigon-gonnoc/Pico-PIO-USB](https://github.com/sekigon-gonnoc/Pico-PIO-USB): full-speed and low-speed host and full-speed device on the RP2040's PIO; TinyUSB with native USB as device and PIO-USB as host; the `host_hid_to_device_cdc` example. See also [CNX Software](https://www.cnx-software.com/2022/02/16/raspberry-pi-rp2040-gains-an-extra-usb-port-through-pio/) and [Adafruit: using a keyboard with USB host](https://learn.adafruit.com/using-a-keyboard-with-usb-host?view=all), which notes the core and PIO it takes and the Pico W radio conflict.
2. [rp-pio-usb-host](https://docs.rs/rp-pio-usb-host): the same host on RP2040 and RP235x.
3. [Espressif: USB peripheral overview](https://docs.espressif.com/projects/esp-iot-solution/en/release-v2.0/usb/usb_overview/usb_overview.html) and [USB-OTG](https://docs.espressif.com/projects/esp-iot-solution/en/release-v2.0/usb/usb_overview/usb_otg.html): the shared PHY, full speed only, HID host.
4. [ESP-IDF: USB Host maintainers' notes (DWC_OTG)](https://docs.espressif.com/projects/esp-idf/en/v5.3/esp32s3/api-reference/peripherals/usb_host/usb_host_notes_dwc_otg.html) and [USB PHY](https://docs.espressif.com/projects/esp-iot-solution/en/release-v2.0/usb/usb_overview/usb_phy.html): FS/LS only; an external PHY to run both controllers.
5. USB 2.0 specification, chapter 9 (device framework), summarised in [these slides](https://www.slideshare.net/slideshow/usb-specification-20-chapter-9-device-framework/13224482) and by [Microchip: detecting a high-speed device](https://developerhelp.microchip.com/xwiki/bin/view/applications/usb/detecting-high-speed-device): a high-speed-capable device must reset successfully at full speed. Check the specification's text (section 7.1 and chapter 9) before relying on the exact wording.
6. [Pimoroni: USB-C plug breakout (USB 3.0)](https://shop.pimoroni.com/en-ca/products/usb-type-c-plug-breakout-usb-3-0) and a [breakout datasheet](https://media.jaycar.com.au/product/resources/PP2082_datasheetMain_171075.pdf): 90 Ω differential routing; CC must be handled for anything to be negotiated.
7. [TI TUSB564-Q1 application notes](https://ti.com/document-viewer/lit/html/slla653) and [TIDA-01620](https://ti.com/tool/TIDA-01620): DisplayPort Alt Mode over USB-C, where a mux or redriver is needed.
8. [TI TDP2044](https://www.ti.com/lit/gpn/tdp2044) and [Diodes PI3DPX1207B](https://diodes.com/datasheet/download/PI3DPX1207B.pdf): DP redrivers that snoop AUX; option D.
9. [Raspberry Pi: Pico 2 W](https://www.raspberrypi.com/news/raspberry-pi-pico-2-w/): RP2350 with the CYW43439 radio, Bluetooth 5.2, $7.
10. [Android `BluetoothGatt.requestConnectionPriority`](https://developer.android.com/reference/android/bluetooth/BluetoothGatt.html); typical intervals from [Nordic DevZone](https://devzone.nordicsemi.com/f/nordic-q-a/110350/android-ble) and [TI E2E](https://e2e.ti.com/support/wireless_connectivity/bluetooth_low_energy/f/538/t/626571): 11.25 to 15 ms with high priority, set by the phone and not guaranteed.
11. [XREAL Hub at B&H](https://www.bhphotovideo.com/c/product/1914291-REG/xreal_xrea_hub_hub.html): a pass-through charging adapter for glasses that keeps Alt Mode video up to 120 Hz.

## Version history

| Date | Version | Change |
|---|---|---|
| 2026-12-27 | 1.0 | First version: architecture, passthrough options, MCU and link choice, go/no-go gates G1 to G6, cost estimates (execution plan 6.5). |
