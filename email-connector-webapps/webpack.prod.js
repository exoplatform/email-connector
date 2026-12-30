const path = require('path');
const ESLintPlugin = require('eslint-webpack-plugin');
const { VueLoaderPlugin } = require('vue-loader');

const config = {
  context: path.resolve(__dirname, '.'),
  mode: 'production',
  module: {
    rules: [
      {
        test: /\.js$/,
        exclude: /node_modules/,
        use: [
          'babel-loader',
        ]
      },
      {
        test: /\.vue$/,
        use: [
          'vue-loader',
        ]
      }
    ]
  },
  entry: {
    emailConnectorAdministration : './src/main/webapp/vue-apps/email-connector-administration/main.js',
    emailConnectorUserSetting : './src/main/webapp/vue-apps/email-connector-user-setting/main.js',
    emailConnectorCommon : './src/main/webapp/vue-apps/email-connector-common/main.js',
    emailConnectorMailBox: './src/main/webapp/vue-apps/email-connector-mail-box/main.js',
    emailConnectorMailBoxExtension: './src/main/webapp/vue-apps/email-connector-mail-box/extensions.js',
    emailConnectorContacts: './src/main/webapp/vue-apps/email-connector-contacts/main.js',
    emailConnectorContactsExtension: './src/main/webapp/vue-apps/email-connector-contacts/extensions.js',
    emailConnectorNotificationExtension: './src/main/webapp/vue-apps/email-connector-notification-extension/main.js',
    emailConnectorDocumentsExtension: './src/main/webapp/vue-apps/email-connector-documents-extension/main.js',
    emailConnectorChatActionExtension: './src/main/webapp/vue-apps/email-connector-chat-extension/main.js',
    emailConnectorChatContactDrawers: './src/main/webapp/vue-apps/email-connector-chat-extension/drawers.js',
    emailConnectorFavoriteDrawerExtension: './src/main/webapp/vue-apps/email-connector-favorite-drawer-extension/main.js',
    emailConnectorAiToolGrantGroupExtension: './src/main/webapp/vue-apps/email-connector-ai-tool-grant-group-extension/main.js',
    emailConnectorAiAgentChatExtension: './src/main/webapp/vue-apps/email-connector-ai-agent-chat-extension/main.js',
    emailSearch: './src/main/webapp/vue-apps/email-connector-search/main.js',
    emailContactsSearch: './src/main/webapp/vue-apps/email-connector-contacts-search/main.js',
    emailConnectorProfileExtension: './src/main/webapp/vue-apps/email-connector-profile-extension/main.js',
    emailConnectorContentLinkExtension: './src/main/webapp/vue-apps/email-connector-content-link-extension/main.js',
  },
  output: {
    path: path.join(__dirname, 'target/email-connector/'),
    filename: 'js/[name].bundle.js',
    libraryTarget: 'amd'
  },
  plugins: [
    new ESLintPlugin({
      files: [
        './src/main/webapp/vue-apps/*.js',
        './src/main/webapp/vue-apps/*.vue',
        './src/main/webapp/vue-apps/**/*.js',
        './src/main/webapp/vue-apps/**/*.vue',
      ],
    }),
    new VueLoaderPlugin()
  ],
  externals: {
    vue: 'Vue',
    vuetify: 'Vuetify',
    jquery: '$',
  },
};

module.exports = config;
