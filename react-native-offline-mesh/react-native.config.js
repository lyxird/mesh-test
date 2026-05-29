module.exports = {
  dependency: {
    platforms: {
      android: {
        sourceDir: './android',
        packageImportPath: 'import com.offlinemesh.reactnative.OfflineMeshPackage;',
        packageInstance: 'new OfflineMeshPackage()',
      },
    },
  },
};
