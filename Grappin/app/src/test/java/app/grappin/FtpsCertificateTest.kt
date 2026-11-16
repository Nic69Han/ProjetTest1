package app.grappin

import app.grappin.remote.CertificateRejectedException
import app.grappin.remote.FtpConnector
import app.grappin.remote.RemoteOptions
import app.grappin.remote.RemoteProtocol
import app.grappin.remote.RemoteTarget
import org.apache.ftpserver.FtpServer
import org.apache.ftpserver.FtpServerFactory
import org.apache.ftpserver.ftplet.Authority
import org.apache.ftpserver.listener.ListenerFactory
import org.apache.ftpserver.ssl.SslConfigurationFactory
import org.apache.ftpserver.usermanager.PropertiesUserManagerFactory
import org.apache.ftpserver.usermanager.impl.BaseUser
import org.apache.ftpserver.usermanager.impl.WritePermission
import org.junit.After
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** An FTPS server with a self-signed certificate is refused (it used to be accepted whatever it presented). */
class FtpsCertificateTest {
    @get:Rule val tmp = TemporaryFolder()
    private var server: FtpServer? = null

    @After fun stop() { server?.stop() }

    private fun selfSignedKeystore(): File? {
        val ks = File(tmp.root, "server.jks")
        val keytool = File(System.getProperty("java.home"), "bin/keytool")
        if (!keytool.canExecute()) return null
        val p = ProcessBuilder(
            keytool.path, "-genkeypair", "-alias", "s", "-keyalg", "RSA", "-keysize", "2048", "-validity", "2", "-dname", "CN=127.0.0.1",
            "-keystore", ks.path, "-storepass", "changeit", "-keypass", "changeit",
        ).redirectErrorStream(true).start()
        p.inputStream.readBytes()
        return if (p.waitFor() == 0 && ks.exists()) ks else null
    }

    @Test fun aSelfSignedCertificateIsRejected() {
        val ks = selfSignedKeystore()
        assumeTrue("keytool is not available", ks != null)
        val root = tmp.newFolder("srv")
        val f = FtpServerFactory()
        val lf = ListenerFactory().apply {
            port = 0
            sslConfiguration = SslConfigurationFactory().apply { keystoreFile = ks; keystorePassword = "changeit"; keyPassword = "changeit" }.createSslConfiguration()
            isImplicitSsl = false
        }
        f.addListener("default", lf.createListener())
        val um = PropertiesUserManagerFactory().createUserManager()
        um.save(BaseUser().apply { name = "bob"; password = "secret"; homeDirectory = root.absolutePath; enabled = true; authorities = listOf<Authority>(WritePermission()) })
        f.userManager = um
        server = f.createServer().also { it.start() }
        val port = f.listeners["default"]!!.port
        try {
            FtpConnector().connect(RemoteTarget(RemoteProtocol.FTPS, "127.0.0.1", port, "bob", "secret", null, null), RemoteOptions(timeoutMs = 10_000))
            fail("a certificate nobody vouches for must not be accepted")
        } catch (e: CertificateRejectedException) {
            // expected
        }
    }
}
