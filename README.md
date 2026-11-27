# QuestTune 3S

Gerenciador experimental e gratuito de perfis de desempenho para jogos e apps no Meta Quest 3S. Projeto Android em Kotlin e Jetpack Compose, com auxiliar ADB em Python para usar pelo USB. Funciona sem conta e o auxiliar roda no computador do usuário.

## Baixar e testar

Baixe o ZIP em [Releases](https://github.com/Drizinhof/questtune-3s/releases), extraia e siga o guia incluído. Esta beta usa um APK de depuração. A abertura no Quest 3S e a comunicação USB com o auxiliar foram verificadas. A escrita e a restauração das propriedades foram verificadas no Quest 3S. O desempenho em jogos ainda precisa de medição.

O auxiliar usa ADB autorizado e uma API local sem autenticação. Mantenha o auxiliar em `127.0.0.1` e use o encaminhamento USB conforme o guia. Ajustes globais afetam o visor inteiro durante o uso.

## Conectar por USB no Mac

Com o APK instalado, conecte o Quest por cabo e aceite **Allow USB debugging** no visor. Dê dois cliques em **Conectar QuestTune.command**. O atalho abre o app e inicia o auxiliar. Mantenha o cabo e o Terminal abertos enquanto quiser aplicar ou restaurar perfis. Se o Mac não encontrar o ADB, extraia o Platform-Tools do Google e coloque a pasta `platform-tools` ao lado do atalho.

No visor, escolha um jogo e selecione **Turbo** para mais nitidez a 90 Hz, **120 Hz** em jogos compatíveis ou **Desempenho** para reduzir a resolução a 90 Hz. Use **Restaurar** para voltar aos valores de antes da aplicação. O Turbo pode consumir mais bateria e aquecer mais o visor.

## Compilar

Requisitos de desenvolvimento incluem JDK 17, Gradle 8.7, Android SDK Platform 34 e Build Tools 34.0.0. Configure `ANDROID_HOME` antes de rodar o Gradle. Para testar o auxiliar, use Python 3.9+.

```sh
gradle testDebugUnitTest assembleDebug
python3 -m unittest discover -s mac-adb-helper/tests -v
```

O APK de depuração sai em `app/build/outputs/apk/debug/app-debug.apk`.

## Contribuir

Abra uma issue com o modelo do Quest, a versão do Horizon OS e os passos para reproduzir o problema. Para colaborar com código, envie um pull request pequeno e indique como testou. As primeiras prioridades são validar aplicação e restauração em dois jogos, testar recuperação após desconexão e melhorar a descoberta de apps instalados manualmente.

[Android Debug Bridge](https://developer.android.com/tools/adb)
