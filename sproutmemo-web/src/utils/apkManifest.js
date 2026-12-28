/**
 * 浏览器端零依赖 APK 清单元数据解析工具（仅读取 ZIP 尾部目录与 AndroidManifest.xml）。
 *
 * 与后端 `app/services/apk_parser.py` 保持 1:1 协议一致：
 * - 通过 `file.slice()` 按需读取 EOCD、Central Directory 与压缩后的 `AndroidManifest.xml`（约 36KB）。
 * - 支持 Stored（0）与 Deflate（8，依赖浏览器原生 `DecompressionStream('deflate-raw')`）。
 * - 解析失败或环境不支持时抛出错误，由调用方优雅降级为服务端校验。
 */

const SIG_EOCD = 0x06054b50;
const SIG_CD_HEADER = 0x02014b50;
const SIG_LOCAL_HEADER = 0x04034b50;
const MAX_EOCD_SEARCH = 65557;

const RES_STRING_POOL_TYPE = 0x0001;
const RES_XML_TYPE = 0x0003;
const RES_XML_START_ELEMENT_TYPE = 0x0102;
const RES_XML_RESOURCE_MAP_TYPE = 0x0180;
const FLAG_UTF8 = 0x0100;

const ATTR_RES_VERSION_CODE = 0x0101021b;
const ATTR_RES_VERSION_NAME = 0x0101021c;
const ATTR_RES_VERSION_CODE_MAJOR = 0x01010576;

const TYPE_STRING = 0x03;
const TYPE_INT_DEC = 0x10;
const TYPE_INT_HEX = 0x11;

const utf8Decoder = new TextDecoder('utf-8');
const utf16leDecoder = new TextDecoder('utf-16le');

function readLength8(bytes, pos) {
  if (pos >= bytes.length) throw new Error('APK 清单字符串池长度字段越界');
  const first = bytes[pos];
  pos += 1;
  if (first & 0x80) {
    if (pos >= bytes.length) throw new Error('APK 清单字符串池扩展长度字段越界');
    const second = bytes[pos];
    pos += 1;
    return [((first & 0x7f) << 8) | second, pos];
  }
  return [first, pos];
}

function readLength16(view, pos, totalLen) {
  if (pos + 2 > totalLen) throw new Error('APK 清单 UTF-16 字符串池长度字段越界');
  const first = view.getUint16(pos, true);
  pos += 2;
  if (first & 0x8000) {
    if (pos + 2 > totalLen) throw new Error('APK 清单 UTF-16 字符串池扩展长度字段越界');
    const second = view.getUint16(pos, true);
    pos += 2;
    return [((first & 0x7fff) << 16) | second, pos];
  }
  return [first, pos];
}

function parseStringPool(bytes, view, chunkOffset, headerSize, chunkSize) {
  if (headerSize < 28 || chunkOffset + chunkSize > bytes.length) {
    throw new Error('APK 清单字符串池头信息损坏');
  }
  const stringCount = view.getUint32(chunkOffset + 8, true);
  const flags = view.getUint32(chunkOffset + 16, true);
  const stringsStart = view.getUint32(chunkOffset + 20, true);
  const isUtf8 = (flags & FLAG_UTF8) !== 0;
  const offsetsPos = chunkOffset + headerSize;
  const dataBase = chunkOffset + stringsStart;
  const chunkEnd = chunkOffset + chunkSize;

  if (offsetsPos + stringCount * 4 > chunkEnd) {
    throw new Error('APK 清单字符串偏移表越界');
  }

  const result = [];
  for (let i = 0; i < stringCount; i++) {
    const strRelOffset = view.getUint32(offsetsPos + i * 4, true);
    let pos = dataBase + strRelOffset;
    if (pos >= chunkEnd) {
      result.push('');
      continue;
    }
    if (isUtf8) {
      [, pos] = readLength8(bytes, pos);
      const [byteLen, nextPos] = readLength8(bytes, pos);
      pos = nextPos;
      if (pos + byteLen > chunkEnd) throw new Error('APK 清单 UTF-8 字符串内容越界');
      result.push(utf8Decoder.decode(bytes.subarray(pos, pos + byteLen)));
    } else {
      const [charLen, nextPos] = readLength16(view, pos, chunkEnd);
      pos = nextPos;
      const byteLen = charLen * 2;
      if (pos + byteLen > chunkEnd) throw new Error('APK 清单 UTF-16 字符串内容越界');
      result.push(utf16leDecoder.decode(bytes.subarray(pos, pos + byteLen)));
    }
  }
  return result;
}

function parseResourceMap(view, chunkOffset, headerSize, chunkSize) {
  const payloadStart = chunkOffset + headerSize;
  const payloadEnd = chunkOffset + chunkSize;
  const count = Math.max(0, Math.floor((payloadEnd - payloadStart) / 4));
  const resMap = new Map();
  for (let i = 0; i < count; i++) {
    resMap.set(i, view.getUint32(payloadStart + i * 4, true));
  }
  return resMap;
}

function parseBinaryManifestXml(axmlBuffer) {
  const bytes = new Uint8Array(axmlBuffer);
  const view = new DataView(axmlBuffer);
  const totalLen = bytes.length;
  if (totalLen < 8) throw new Error('AndroidManifest.xml 内容过短');

  const xmlType = view.getUint16(0, true);
  const xmlHeaderSize = view.getUint16(2, true);
  const xmlChunkSize = view.getUint32(4, true);
  if (xmlType !== RES_XML_TYPE) throw new Error('AndroidManifest.xml 并非二进制 AXML 格式');

  const parseEnd = xmlChunkSize >= xmlHeaderSize ? Math.min(totalLen, xmlChunkSize) : totalLen;
  let offset = xmlHeaderSize;
  let strings = [];
  let resMap = new Map();

  while (offset + 8 <= parseEnd) {
    const chunkType = view.getUint16(offset, true);
    const headerSize = view.getUint16(offset + 2, true);
    const chunkSize = view.getUint32(offset + 4, true);
    if (chunkSize < 8 || offset + chunkSize > totalLen) break;

    if (chunkType === RES_STRING_POOL_TYPE) {
      strings = parseStringPool(bytes, view, offset, headerSize, chunkSize);
    } else if (chunkType === RES_XML_RESOURCE_MAP_TYPE) {
      resMap = parseResourceMap(view, offset, headerSize, chunkSize);
    } else if (chunkType === RES_XML_START_ELEMENT_TYPE) {
      const extOffset = offset + headerSize;
      if (extOffset + 20 > offset + chunkSize) break;
      const nameIdx = view.getInt32(extOffset + 4, true);
      const attrStart = view.getUint16(extOffset + 8, true);
      const attrSize = view.getUint16(extOffset + 10, true);
      const attrCount = view.getUint16(extOffset + 12, true);
      const tagName = nameIdx >= 0 && nameIdx < strings.length ? strings[nameIdx] : '';

      if (tagName === 'manifest') {
        let pkgName = '';
        let versionCodeMinor = null;
        let versionCodeMajor = 0;
        let versionName = '';
        let attrCursor = extOffset + attrStart;
        const step = attrSize >= 20 ? attrSize : 20;

        for (let i = 0; i < attrCount; i++) {
          if (attrCursor + 20 > offset + chunkSize) break;
          const attrNameIdx = view.getInt32(attrCursor + 4, true);
          const rawValIdx = view.getInt32(attrCursor + 8, true);
          const typedType = view.getUint8(attrCursor + 15);
          const typedData = view.getUint32(attrCursor + 16, true);
          attrCursor += step;

          const attrName = attrNameIdx >= 0 && attrNameIdx < strings.length ? strings[attrNameIdx] : '';
          const attrResId = resMap.get(attrNameIdx);

          if (attrName === 'package') {
            if (rawValIdx >= 0 && rawValIdx < strings.length) {
              pkgName = strings[rawValIdx].trim();
            } else if (typedType === TYPE_STRING && typedData < strings.length) {
              pkgName = strings[typedData].trim();
            }
          } else if (attrResId === ATTR_RES_VERSION_CODE || attrName === 'versionCode') {
            if (typedType === TYPE_INT_DEC || typedType === TYPE_INT_HEX) {
              versionCodeMinor = typedData;
            } else if (rawValIdx >= 0 && rawValIdx < strings.length && /^\d+$/.test(strings[rawValIdx])) {
              versionCodeMinor = Number(strings[rawValIdx]);
            }
          } else if (attrResId === ATTR_RES_VERSION_CODE_MAJOR || attrName === 'versionCodeMajor') {
            if (typedType === TYPE_INT_DEC || typedType === TYPE_INT_HEX) {
              versionCodeMajor = typedData;
            }
          } else if (attrResId === ATTR_RES_VERSION_NAME || attrName === 'versionName') {
            if (rawValIdx >= 0 && rawValIdx < strings.length) {
              versionName = strings[rawValIdx].trim();
            } else if (typedType === TYPE_STRING && typedData < strings.length) {
              versionName = strings[typedData].trim();
            } else if (typedType === TYPE_INT_DEC || typedType === TYPE_INT_HEX) {
              versionName = String(typedData);
            }
          }
        }

        const fullVersionCode =
          versionCodeMinor !== null
            ? (versionCodeMajor >>> 0) * 0x100000000 + (versionCodeMinor >>> 0)
            : 0;
        return { packageName: pkgName, versionCode: fullVersionCode, versionName };
      }
    }
    offset += chunkSize;
  }

  throw new Error('未能从 AndroidManifest.xml 中定位 manifest 节点');
}

async function inflateRawBytes(compressedBuffer) {
  if (typeof DecompressionStream !== 'function') {
    throw new Error('当前浏览器不支持 DecompressionStream 解压');
  }
  const stream = new Blob([compressedBuffer])
    .stream()
    .pipeThrough(new DecompressionStream('deflate-raw'));
  return new Response(stream).arrayBuffer();
}

/** 解析用户选择的 APK 文件（File / Blob）并提取核心清单信息。 */
export async function parseApkManifest(file) {
  if (!file || file.size < 22) throw new Error('文件过小，不是有效的 APK 归档包');

  const tailSize = Math.min(file.size, MAX_EOCD_SEARCH);
  const tailBuffer = await file.slice(file.size - tailSize, file.size).arrayBuffer();
  const tailView = new DataView(tailBuffer);
  let eocdOffset = -1;
  for (let pos = tailSize - 22; pos >= 0; pos--) {
    if (tailView.getUint32(pos, true) !== SIG_EOCD) continue;
    const commentLen = tailView.getUint16(pos + 20, true);
    if (pos + 22 + commentLen === tailSize) {
      eocdOffset = pos;
      break;
    }
  }
  if (eocdOffset < 0) throw new Error('未找到 ZIP EOCD 目录尾标识');

  const cdSize = tailView.getUint32(eocdOffset + 12, true);
  const cdOffset = tailView.getUint32(eocdOffset + 16, true);
  if (cdOffset + cdSize > file.size) throw new Error('APK 中央目录偏移越界');

  const cdBuffer = await file.slice(cdOffset, cdOffset + cdSize).arrayBuffer();
  const cdBytes = new Uint8Array(cdBuffer);
  const cdView = new DataView(cdBuffer);
  const abiSet = new Set();
  let manifestEntry = null;
  let cursor = 0;

  while (cursor + 46 <= cdBytes.length) {
    if (cdView.getUint32(cursor, true) !== SIG_CD_HEADER) break;
    const compressionMethod = cdView.getUint16(cursor + 10, true);
    const compressedSize = cdView.getUint32(cursor + 20, true);
    const fileNameLen = cdView.getUint16(cursor + 28, true);
    const extraLen = cdView.getUint16(cursor + 30, true);
    const commentLen = cdView.getUint16(cursor + 32, true);
    const localHeaderOffset = cdView.getUint32(cursor + 42, true);
    const nameStart = cursor + 46;
    const nameEnd = nameStart + fileNameLen;
    if (nameEnd > cdBytes.length) break;

    const name = utf8Decoder.decode(cdBytes.subarray(nameStart, nameEnd));
    if (name.startsWith('lib/')) {
      const parts = name.split('/');
      if (parts.length >= 3 && parts[1]) abiSet.add(parts[1]);
    }
    if (name === 'AndroidManifest.xml') {
      manifestEntry = { compressionMethod, compressedSize, localHeaderOffset };
    }
    cursor = nameEnd + extraLen + commentLen;
  }

  if (!manifestEntry) throw new Error('APK 缺少 AndroidManifest.xml');

  const lhEnd = Math.min(file.size, manifestEntry.localHeaderOffset + 30);
  const lhBuffer = await file.slice(manifestEntry.localHeaderOffset, lhEnd).arrayBuffer();
  const lhView = new DataView(lhBuffer);
  if (lhBuffer.byteLength < 30 || lhView.getUint32(0, true) !== SIG_LOCAL_HEADER) {
    throw new Error('AndroidManifest.xml 本地文件头损坏');
  }
  const lhNameLen = lhView.getUint16(26, true);
  const lhExtraLen = lhView.getUint16(28, true);
  const dataStart = manifestEntry.localHeaderOffset + 30 + lhNameLen + lhExtraLen;
  const dataEnd = dataStart + manifestEntry.compressedSize;
  if (dataEnd > file.size) throw new Error('AndroidManifest.xml 压缩数据越界');

  const rawData = await file.slice(dataStart, dataEnd).arrayBuffer();
  let axmlBuffer;
  if (manifestEntry.compressionMethod === 0) {
    axmlBuffer = rawData;
  } else if (manifestEntry.compressionMethod === 8) {
    axmlBuffer = await inflateRawBytes(rawData);
  } else {
    throw new Error(`暂不支持的 ZIP 压缩方式：${manifestEntry.compressionMethod}`);
  }

  const parsed = parseBinaryManifestXml(axmlBuffer);
  if (!parsed.packageName || parsed.versionCode <= 0 || !parsed.versionName) {
    throw new Error('APK 清单缺少有效的包名或版本字段');
  }

  return {
    packageName: parsed.packageName,
    versionCode: parsed.versionCode,
    versionName: parsed.versionName,
    abiList: Array.from(abiSet).sort()
  };
}

