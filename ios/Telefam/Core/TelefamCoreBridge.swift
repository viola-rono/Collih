import Foundation
import TelefamCoreC

enum TelefamCoreBridge {
    static func validateAndFormatPhone(isoCountry: String, dialCode: String, rawNumber: String) -> String? {
        var buffer = [CChar](repeating: 0, count: 32)
        let ok = isoCountry.withCString { isoPtr in
            dialCode.withCString { dialPtr in
                rawNumber.withCString { rawPtr in
                    telefam_validate_and_format_phone(isoPtr, dialPtr, rawPtr, &buffer, buffer.count)
                }
            }
        }
        guard ok == 1 else { return nil }
        return String(cString: buffer)
    }

    static func hmacSha256Hex(key: Data, message: Data) -> String? {
        var hexBuffer = [CChar](repeating: 0, count: 65)
        let ok = key.withUnsafeBytes { keyPtr in
            message.withUnsafeBytes { msgPtr in
                telefam_hmac_sha256_hex(
                    keyPtr.bindMemory(to: UInt8.self).baseAddress,
                    key.count,
                    msgPtr.bindMemory(to: UInt8.self).baseAddress,
                    message.count,
                    &hexBuffer,
                    hexBuffer.count
                )
            }
        }
        guard ok == 1 else { return nil }
        return String(cString: hexBuffer)
    }

    static func evaluateTamperRisk() -> UInt32 {
        telefam_evaluate_tamper_risk()
    }
}
