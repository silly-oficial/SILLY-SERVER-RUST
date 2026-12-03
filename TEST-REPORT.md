# Validação 3.0.3
## Diagnóstico confirmado da versão 3.0.2
GitHub Actions run 47102363895 / artifact android-smoke: FATAL EXCEPTION main; java.lang.NullPointerException: Attempt to invoke virtual method 'android.view.WindowInsetsController com.android.internal.policy.DecorView.getWindowInsetsController()' on a null object reference; PhoneWindow.getInsetsController (PhoneWindow.java:4140), MainActivity.onCreate (MainActivity.java:156). Android exit-info: APP CRASH(EXCEPTION).
## Correção e regressão
A aparência das barras é aplicada por View.getWindowInsetsController() somente após attach, sem acesso prematuro a PhoneWindow.
O workflow valida abertura limpa, reinício, catálogo inválido (sem apagá-lo), recuperação, visibilidade da Activity e ausência de crashes. Captura buffers de crash, logs completos e histórico de encerramento em caso de falha.
A conclusão depende da execução do GitHub Actions correspondente. Ainda requer teste em aparelho ARM64 físico e túnel real; não há benchmark de RAM real.
