import {fileURLToPath} from 'node:url';
import {defineConfig} from 'vite';
import jahiaFederationPlugin from '@jahia/vite-federation-plugin';
import sbom from 'rollup-plugin-sbom';

export default defineConfig(({mode}) => ({
    build: {
        outDir: 'src/main/resources/javascript/apps'
    },
    css: {
        modules: {
            // Keep the class names unscoped, as the webpack build did
            generateScopedName: '[local]'
        }
    },
    // The federation plugin forces a production build of React, so Vitest runs without it
    plugins: mode === 'test' ? [] : [
        jahiaFederationPlugin({
            exposes: {
                './init': './src/javascript/init.js'
            }
        }),
        sbom({specVersion: '1.4', rootComponentType: 'library', outDir: 'bom'})
    ],
    test: {
        environment: 'node',
        globals: true,
        include: ['src/javascript/**/__tests__/**/*.test.{js,jsx}'],
        alias: [
            {
                find: /^.*\.s?css$/,
                replacement: fileURLToPath(new URL('./src/javascript/JcrStats/__tests__/styleMock.js', import.meta.url))
            }
        ],
        coverage: {
            provider: 'v8',
            include: ['src/javascript/**/*.{js,jsx}'],
            exclude: ['src/javascript/init.js', 'src/javascript/**/__tests__/**'],
            reporter: ['lcov', 'text-summary']
        }
    }
}));
