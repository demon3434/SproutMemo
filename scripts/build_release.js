const { execSync } = require('child_process');
const fs = require('fs');
const path = require('path');

const rootDir = path.resolve(__dirname, '..');
const androidDir = path.join(rootDir, 'sproutmemo-android');
const jbrPath = 'D:\\Program Files\\04.IDE\\Android Studio\\jbr';

console.log('========================================================');
console.log('🚀 正在构建 SproutMemo Android Release APK...');
console.log('========================================================');

if (!fs.existsSync(jbrPath)) {
  console.error('[!] 错误: 未找到 JBR 路径:', jbrPath);
  process.exit(1);
}

const env = {
  ...process.env,
  JAVA_HOME: jbrPath,
  PATH: `${path.join(jbrPath, 'bin')};${process.env.PATH}`
};

console.log('[*] 正在执行 Gradle 构建: gradlew.bat assembleRelease...');
try {
  execSync('gradlew.bat assembleRelease', {
    cwd: androidDir,
    env,
    stdio: 'inherit'
  });
  console.log('\n[+] Gradle assembleRelease 构建成功！');
} catch (err) {
  console.error('\n[!] Gradle 构建失败:', err.message);
  process.exit(1);
}

const targetAbi = 'arm64-v8a';
const apkOutput = path.join(androidDir, `app/build/outputs/apk/release/app-${targetAbi}-release.apk`);
if (!fs.existsSync(apkOutput)) {
  console.error('[!] 错误: 未在输出目录找到 APK 文件:', apkOutput);
  process.exit(1);
}

const stat = fs.statSync(apkOutput);
const sizeMb = (stat.size / (1024 * 1024)).toFixed(2);

const gradleContent = fs.readFileSync(path.join(androidDir, 'app/build.gradle.kts'), 'utf8');
const verMatch = gradleContent.match(/versionName\s*=\s*"([^"]+)"/);
const appVersion = verMatch ? verMatch[1] : '1.0';

console.log('\n========================================================');
console.log(`🎉 Release APK v${appVersion} (${targetAbi}) 打包成功！`);
console.log(`APK 文件大小: ${sizeMb} MB`);
console.log(`输出路径: ${apkOutput}`);
console.log('========================================================\n');
