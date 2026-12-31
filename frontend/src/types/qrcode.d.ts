/**
 * Minimal declarations for the parts of the (dependency-free) `qrcode` package this app uses.
 * The package ships no types and `@types/qrcode` is deliberately not a dependency, so only the
 * pure, DOM-free `create` entry point is declared - the QR matrix is rendered to an SVG string
 * in `utils/ticketQr` without any renderer from the package.
 */
declare module 'qrcode' {
  export interface QRBitMatrix {
    readonly size: number
    get(row: number, col: number): boolean
  }

  export interface QRCodeInstance {
    modules: QRBitMatrix
    version: number
  }

  export interface QRCodeCreateOptions {
    errorCorrectionLevel?: 'L' | 'M' | 'Q' | 'H'
    version?: number
    maskPattern?: number
  }

  function create(data: string, options?: QRCodeCreateOptions): QRCodeInstance

  const QRCode: { create: typeof create }
  export default QRCode
}
