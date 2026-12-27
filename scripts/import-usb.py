"""Pair a trusted, USB-connected Android device with a Command Code account."""
import getpass
import hashlib
import hmac
import re
import socket
import subprocess
import sys
import warnings


def adb(*args):
    return subprocess.run(["adb", "-d", *args], check=True, capture_output=True,
                          text=True, timeout=8).stdout.strip()


def exact(peer, size):
    data = bytearray()
    while len(data) < size:
        chunk = peer.recv(size - len(data))
        if not chunk:
            raise ConnectionError()
        data.extend(chunk)
    return bytes(data)


def transfer(peer, code, key):
    nonce = exact(peer, 32)

    def proof(role, data=b""):
        return hmac.digest(code, role + nonce + data, "sha256")

    peer.sendall(proof(b"C"))
    if not hmac.compare_digest(exact(peer, 32), proof(b"D")):
        raise ConnectionError()
    peer.sendall(len(key).to_bytes(2, "big") + key + proof(b"K", key))
    if exact(peer, 1) != b"\x01":
        raise ConnectionError()


def main():
    if not sys.stdin.isatty():
        sys.exit("Use an interactive terminal on a trusted computer.")
    warnings.simplefilter("error", getpass.GetPassWarning)
    code = "".join(getpass.getpass("Pairing code on the device: ").split()).lower().encode("ascii")
    if not re.fullmatch(b"[0-9a-f]{24}", code):
        sys.exit("Expected six groups of four hex digits.")
    key = getpass.getpass("Command Code key: ").strip().encode("ascii")
    if not re.fullmatch(b"[A-Za-z0-9._~-]{12,256}", key) or key.startswith(b"rc-"):
        sys.exit("Check the Command Code key.")
    address = "localabstract:jingy.usb." + hashlib.sha256(code).hexdigest()[:24]
    port = int(adb("forward", "tcp:0", address))
    try:
        with socket.create_connection(("127.0.0.1", port), timeout=5) as peer:
            transfer(peer, code, key)
    finally:
        adb("forward", "--remove", "tcp:" + str(port))


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, subprocess.SubprocessError, getpass.GetPassWarning, EOFError):
        sys.exit("Import not confirmed. Check the device, USB debugging and adb forward --list.")
    print("Command Code key saved on the device.")
