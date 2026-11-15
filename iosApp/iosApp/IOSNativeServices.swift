import CryptoKit
import Foundation
import ImageIO
import PhotosUI
import Security
import UIKit
import UniformTypeIdentifiers
import ComposeApp

/// Native services for the shared app. No credentials are written to UserDefaults or files.
final class IOSNativeServices: NSObject, IOSNativeBridge, PHPickerViewControllerDelegate, UIAdaptivePresentationControllerDelegate {
    weak var presenter: UIViewController?
    private weak var picker: PHPickerViewController?
    private var imageCompletion: ((IOSPickedImage?) -> KotlinUnit)?
    private var selectionID: UUID?
    private let keychainService = "com.wcwdfu.cannect.preferences-and-session"

    func readSecureValue(key: String) -> String? {
        var query = keychainQuery(key)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess,
              let data = result as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    func writeSecureValue(key: String, value: String?) -> Bool {
        let query = keychainQuery(key)
        guard let value else {
            let status = SecItemDelete(query as CFDictionary)
            return status == errSecSuccess || status == errSecItemNotFound
        }
        let attributes: [String: Any] = [kSecValueData as String: Data(value.utf8)]
        let status = SecItemUpdate(query as CFDictionary, attributes as CFDictionary)
        if status == errSecSuccess { return true }
        guard status == errSecItemNotFound else { return false }
        var item = query
        item[kSecValueData as String] = Data(value.utf8)
        item[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        return SecItemAdd(item as CFDictionary, nil) == errSecSuccess
    }

    private func keychainQuery(_ key: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: keychainService,
         kSecAttrAccount as String: key,
         kSecAttrSynchronizable as String: false]
    }

    func openExternalUrl(url: String) -> Bool {
        guard let target = URL(string: url), let scheme = target.scheme?.lowercased(),
              (scheme == "https" && target.host != nil) || (scheme == "mailto" && !target.path.isEmpty),
              UIApplication.shared.canOpenURL(target) else { return false }
        DispatchQueue.main.async { UIApplication.shared.open(target, options: [:], completionHandler: nil) }
        return true
    }

    func copyText(text: String) { DispatchQueue.main.async { UIPasteboard.general.string = text } }

    func shareText(text: String) {
        DispatchQueue.main.async { [weak self] in
            guard let controller = self?.topController() else { return }
            let sheet = UIActivityViewController(activityItems: [text], applicationActivities: nil)
            sheet.popoverPresentationController?.sourceView = controller.view
            sheet.popoverPresentationController?.sourceRect = CGRect(x: controller.view.bounds.midX, y: controller.view.bounds.midY, width: 1, height: 1)
            controller.present(sheet, animated: true)
        }
    }

    func newLoginProof() -> LoginProof? {
        guard let verifierBytes = secureRandomBytes(), let stateBytes = secureRandomBytes() else { return nil }
        let verifier = base64URL(verifierBytes)
        let challenge = base64URL(Data(SHA256.hash(data: Data(verifier.utf8))))
        return LoginProof(verifier: verifier, challenge: challenge, state: base64URL(stateBytes))
    }

    private func secureRandomBytes() -> Data? {
        let count = 32
        var data = Data(count: count)
        let status = data.withUnsafeMutableBytes { buffer in SecRandomCopyBytes(kSecRandomDefault, count, buffer.baseAddress!) }
        return status == errSecSuccess ? data : nil
    }

    private func base64URL(_ data: Data) -> String {
        data.base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
    }

    func chooseImage(completion: @escaping (IOSPickedImage?) -> KotlinUnit) {
        DispatchQueue.main.async { [weak self] in
            guard let self, let controller = self.topController(), self.imageCompletion == nil else {
                _ = completion(nil)
                return
            }
            self.imageCompletion = completion
            self.selectionID = UUID()
            var configuration = PHPickerConfiguration()
            // PHPicker grants access to selected images without broad photo-library authorization.
            configuration.filter = .images
            configuration.selectionLimit = 1
            configuration.preferredAssetRepresentationMode = .compatible
            let picker = PHPickerViewController(configuration: configuration)
            picker.delegate = self
            picker.presentationController?.delegate = self
            self.picker = picker
            controller.present(picker, animated: true)
        }
    }

    func cancelImagePick() {
        DispatchQueue.main.async { [weak self] in
            self?.selectionID = nil
            self?.imageCompletion = nil
            self?.picker?.dismiss(animated: true)
            self?.picker = nil
        }
    }

    func presentationControllerDidDismiss(_ presentationController: UIPresentationController) { finishImage(nil) }

    func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
        picker.dismiss(animated: true)
        self.picker = nil
        guard let result = results.first, let requestID = selectionID else {
            finishImage(nil)
            return
        }
        let provider = result.itemProvider
        let type: UTType
        if provider.hasItemConformingToTypeIdentifier(UTType.png.identifier) { type = .png }
        else if provider.hasItemConformingToTypeIdentifier(UTType.jpeg.identifier) { type = .jpeg }
        else {
            rejectImage("PNG 또는 JPG 이미지를 선택해 주세요.", "Choose a PNG or JPG image.")
            return
        }
        provider.loadFileRepresentation(forTypeIdentifier: type.identifier) { [weak self] url, _ in
            guard let self else { return }
            var selection: IOSPickedImage?
            if let url,
               let size = try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize,
               size > 0, size <= 8_388_608,
               let data = try? Data(contentsOf: url),
               let source = CGImageSourceCreateWithData(data as CFData, [kCGImageSourceShouldCache: false] as CFDictionary),
               let sourceType = CGImageSourceGetType(source),
               let imageType = UTType(sourceType as String),
               imageType == .png || imageType == .jpeg,
               let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
               let width = properties[kCGImagePropertyPixelWidth] as? Int,
               let height = properties[kCGImagePropertyPixelHeight] as? Int,
               width > 0, height > 0, width <= 16_000_000 / height {
                let isPNG = imageType == .png
                selection = IOSPickedImage(data: data, name: "chart.\(isPNG ? "png" : "jpg")", mimeType: isPNG ? "image/png" : "image/jpeg", width: Int32(width), height: Int32(height))
            }
            DispatchQueue.main.async {
                guard self.selectionID == requestID else { return }
                if let selection { self.finishImage(selection) }
                else { self.rejectImage("이미지를 읽지 못했거나 제한을 초과했어요. 8 MB 이하, 1,600만 픽셀 이하의 PNG/JPG를 선택해 주세요.", "Choose a readable PNG/JPG image up to 8 MB and 16 million pixels.") }
            }
        }
    }

    private func finishImage(_ selection: IOSPickedImage?) {
        let completion = imageCompletion
        imageCompletion = nil
        selectionID = nil
        _ = completion?(selection)
    }

    private func rejectImage(_ korean: String, _ english: String) {
        finishImage(nil)
        let englishLanguage = readSecureValue(key: "language") == "en"
        let alert = UIAlertController(title: englishLanguage ? "Chart image" : "차트 이미지", message: englishLanguage ? english : korean, preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: englishLanguage ? "OK" : "확인", style: .default))
        topController()?.present(alert, animated: true)
    }

    private func topController() -> UIViewController? {
        var controller = presenter
        while let presented = controller?.presentedViewController { controller = presented }
        return controller
    }
}
