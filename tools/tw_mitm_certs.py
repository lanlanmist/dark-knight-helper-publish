"""Generate a local CA + server cert for the TW client MITM (local only).

Outputs go to `.cache/tw_mitm` by default (git-ignored), never into the repo.
The TW emulator trusts the CA by filename `ca_hash.txt` (Android cacerts name).
Usually invoked through `python tools/tw_capture.py start` (which also injects the CA).
"""

import argparse
import datetime
import hashlib
import os
from pathlib import Path

from cryptography import x509
from cryptography.hazmat.backends import default_backend
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.x509.oid import NameOID

ROOT = Path(__file__).resolve().parent.parent
DEFAULT_OUT = ROOT / ".cache" / "tw_mitm"


def subject_hash_old(der_subject: bytes) -> str:
    h = hashlib.md5(der_subject).digest()
    # Android cacerts filename: little-endian 32-bit of first 4 bytes, lowercase hex, 8 chars
    v = int.from_bytes(h[:4], "little")
    return f"{v:08x}"


def build(out: Path):
    out.mkdir(parents=True, exist_ok=True)
    now = datetime.datetime.now(datetime.timezone.utc)
    # CA
    ca_key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    ca_name = x509.Name([
        x509.NameAttribute(NameOID.COUNTRY_NAME, "TW"),
        x509.NameAttribute(NameOID.ORGANIZATION_NAME, "Landosol Toolbox Local MITM"),
        x509.NameAttribute(NameOID.COMMON_NAME, "Landosol Local MITM CA"),
    ])
    ca_cert = (
        x509.CertificateBuilder()
        .subject_name(ca_name)
        .issuer_name(ca_name)
        .public_key(ca_key.public_key())
        .serial_number(x509.random_serial_number())
        .not_valid_before(now - datetime.timedelta(days=1))
        .not_valid_after(now + datetime.timedelta(days=365))
        .add_extension(x509.BasicConstraints(ca=True, path_length=None), critical=True)
        .add_extension(
            x509.KeyUsage(digital_signature=True, content_commitment=False, key_encipherment=False,
                          data_encipherment=False, key_agreement=False, key_cert_sign=True,
                          crl_sign=True, encipher_only=False, decipher_only=False),
            critical=True,
        )
        .sign(ca_key, hashes.SHA256(), default_backend())
    )
    # Server cert
    srv_key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    srv_name = x509.Name([
        x509.NameAttribute(NameOID.COUNTRY_NAME, "TW"),
        x509.NameAttribute(NameOID.ORGANIZATION_NAME, "Landosol Toolbox Local MITM"),
        x509.NameAttribute(NameOID.COMMON_NAME, "api-pc.so-net.tw"),
    ])
    san = x509.SubjectAlternativeName([
        x509.DNSName("api-pc.so-net.tw"),
        x509.DNSName("*.so-net.tw"),
        x509.DNSName("so-net.tw"),
        x509.DNSName("*.princessconnect.so-net.tw"),
    ])
    srv_cert = (
        x509.CertificateBuilder()
        .subject_name(srv_name)
        .issuer_name(ca_name)
        .public_key(srv_key.public_key())
        .serial_number(x509.random_serial_number())
        .not_valid_before(now - datetime.timedelta(days=1))
        .not_valid_after(now + datetime.timedelta(days=300))
        .add_extension(x509.BasicConstraints(ca=False, path_length=None), critical=True)
        .add_extension(san, critical=False)
        .add_extension(
            x509.ExtendedKeyUsage([x509.ExtendedKeyUsageOID.SERVER_AUTH]), critical=False,
        )
        .sign(ca_key, hashes.SHA256(), default_backend())
    )
    (out / "ca.key").write_bytes(ca_key.private_bytes(
        serialization.Encoding.PEM, serialization.PrivateFormat.TraditionalOpenSSL,
        serialization.NoEncryption()))
    (out / "ca.pem").write_bytes(ca_cert.public_bytes(serialization.Encoding.PEM))
    (out / "server.key").write_bytes(srv_key.private_bytes(
        serialization.Encoding.PEM, serialization.PrivateFormat.TraditionalOpenSSL,
        serialization.NoEncryption()))
    (out / "server.pem").write_bytes(srv_cert.public_bytes(serialization.Encoding.PEM))

    der_subject = ca_cert.subject.public_bytes(default_backend())
    hash_old = subject_hash_old(der_subject)
    (out / "ca_hash.txt").write_text(hash_old, encoding="utf-8")
    return hash_old


def main():
    parser = argparse.ArgumentParser(description="Generate local CA + server cert for TW MITM")
    parser.add_argument(
        "--out",
        default=os.environ.get("TW_MITM_WORKDIR", str(DEFAULT_OUT)),
        help="directory for ca.key/ca.pem/server.key/server.pem/ca_hash.txt",
    )
    args = parser.parse_args()
    out = Path(args.out).resolve()
    hash_old = build(out)
    print("out:", out)
    print("ca hash_old:", hash_old)
    print("install: push ca.pem to /system/etc/security/cacerts/%s.0 on the emulator" % hash_old)


if __name__ == "__main__":
    main()
