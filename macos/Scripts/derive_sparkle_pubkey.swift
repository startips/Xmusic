#!/usr/bin/env swift
// Derives Sparkle's Base64 EdDSA public key (SUPublicEDKey) from a Sparkle private key on stdin.
// Supports both modern 32-byte Ed25519 seeds (Sparkle 2 generate_keys -x) and legacy 96-byte keys.

import CryptoKit
import Foundation

let inputData = FileHandle.standardInput.readDataToEndOfFile()
guard let rawString = String(data: inputData, encoding: .utf8) else {
    fputs("ERROR: Unable to decode private key from stdin as UTF-8\n", stderr)
    exit(1)
}
let trimmed = rawString.trimmingCharacters(in: .whitespacesAndNewlines)
guard let decoded = Data(base64Encoded: trimmed) else {
    fputs("ERROR: Sparkle private key is not valid Base64\n", stderr)
    exit(1)
}

do {
    let pubKeyData: Data
    if decoded.count == 32 {
        let privKey = try Curve25519.Signing.PrivateKey(rawRepresentation: decoded)
        pubKeyData = privKey.publicKey.rawRepresentation
    } else if decoded.count == 96 {
        // Legacy Sparkle 1/early-2 format: 64-byte expanded private key + 32-byte public key
        pubKeyData = decoded.suffix(32)
    } else {
        fputs("ERROR: Unexpected Sparkle private key byte length: \(decoded.count) (expected 32 or 96)\n", stderr)
        exit(1)
    }
    print(pubKeyData.base64EncodedString())
} catch {
    fputs("ERROR: Failed to derive Sparkle EdDSA public key: \(error)\n", stderr)
    exit(1)
}
