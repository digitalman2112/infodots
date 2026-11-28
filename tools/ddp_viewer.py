"""DDP viewer: see what InfoDots sends, without the LED panel.

Listens for DDP packets on UDP port 4048 (pretending to be WLED), puts each
frame back together, and saves it as frame.png, scaled up 8x so the individual
pixels are easy to see.

Setup:   pip install pillow
Run:     python ddp_viewer.py                    (64x64 panel)
         python ddp_viewer.py --width 256        (256x64 panel)
Then set the "WLED IP address" in the app to this computer's IP address.
Windows may ask to allow Python through the firewall; say yes for private networks.
"""

import argparse
import socket
import time

from PIL import Image

HEADER_SIZE = 10
PUSH_FLAG = 0x01


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--width", type=int, default=64)
    parser.add_argument("--height", type=int, default=64)
    parser.add_argument("--port", type=int, default=4048)
    parser.add_argument("--scale", type=int, default=8, help="enlargement factor for the saved image")
    parser.add_argument("--out", default="frame.png")
    args = parser.parse_args()

    frame_size = args.width * args.height * 3
    frame = bytearray(frame_size)   # the frame being assembled
    received = 0                    # data bytes received for this frame
    count = 0

    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.bind(("0.0.0.0", args.port))
    print(f"Listening on UDP port {args.port} for {args.width}x{args.height} frames ({frame_size} bytes)...")

    while True:
        packet, sender = sock.recvfrom(2048)
        if len(packet) < HEADER_SIZE:
            continue

        flags = packet[0]
        seq = packet[1]
        offset = int.from_bytes(packet[4:8], "big")
        length = int.from_bytes(packet[8:10], "big")
        data = packet[HEADER_SIZE:HEADER_SIZE + length]

        if offset + len(data) > frame_size:
            print(f"  packet goes past the end of the frame (offset {offset}, length {len(data)}). "
                  f"Do --width/--height match the app's settings?")
            continue

        frame[offset:offset + len(data)] = data
        received += len(data)

        # The PUSH flag marks the last packet of a frame: time to show it.
        if flags & PUSH_FLAG:
            count += 1
            note = "" if received == frame_size else f"  INCOMPLETE: got {received} of {frame_size} bytes"
            image = Image.frombytes("RGB", (args.width, args.height), bytes(frame))
            image = image.resize((args.width * args.scale, args.height * args.scale), Image.NEAREST)
            image.save(args.out)
            print(f"{time.strftime('%H:%M:%S')} frame {count} from {sender[0]} seq {seq} -> {args.out}{note}")
            received = 0


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
