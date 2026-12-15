import { useState, useEffect } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { Icon, ToastContainer, useToast, authApi, isAuthenticated } from '../../../../shared';

import '../RecoverPasswordPage/RecoverPasswordPage.css';

/**
 * M27 — Verificación de email. Dos usos:
 *  - Con ?token=... (enlace del correo): confirma la dirección automáticamente al abrir.
 *  - Sin token (p. ej. aviso tras registrarse): permite reenviar el correo si hay sesión.
 */
export function VerifyEmailPage() {
    const navigate = useNavigate();
    const { toasts, showToast } = useToast();
    const [params] = useSearchParams();
    const token = params.get('token');

    // 'verifying' | 'done' | 'invalid' | 'prompt' (sin token: pedir reenvío)
    const [status, setStatus] = useState(token ? 'verifying' : 'prompt');
    const [resending, setResending] = useState(false);

    useEffect(() => {
        if (!token) return;
        authApi.verifyEmail(token)
            .then(() => setStatus('done'))
            .catch(() => setStatus('invalid'));
    }, [token]);

    const handleResend = async () => {
        if (!isAuthenticated()) {
            showToast('Inicia sesión para reenviar el correo de verificación', 'info');
            navigate('/login');
            return;
        }
        setResending(true);
        try {
            await authApi.resendVerificationEmail();
            showToast('Te enviamos un nuevo enlace de verificación. Revisa tu correo.', 'success');
        } catch (e) {
            // 429: demasiados reenvíos; cualquier otro error se muestra tal cual.
            showToast(e.message || 'No se pudo reenviar el correo de verificación', 'danger');
        } finally {
            setResending(false);
        }
    };

    const shell = (children) => (
        <>
            <nav className="nav">
                <Link to="/" className="nav-logo"><img src="/logo.svg" alt="ServiYa" style={{ height: '24px' }} /></Link>
                <div className="nav-spacer" />
                <div className="nav-actions">
                    <Link to="/login" className="btn btn-ghost btn-sm"><Icon name="chevronLeft" size={14} />Ir a iniciar sesión</Link>
                </div>
            </nav>
            <div className="rec-wrap">{children}</div>
            <ToastContainer toasts={toasts} />
        </>
    );

    if (status === 'verifying') {
        return shell(
            <div className="rec-card">
                <div className="rec-ico"><Icon name="mail" size={30} /></div>
                <div className="rec-title">Verificando tu correo…</div>
                <div className="rec-text">Un momento mientras confirmamos tu dirección de correo.</div>
            </div>
        );
    }

    if (status === 'done') {
        return shell(
            <div className="rec-card">
                <div className="rec-ico rec-ico-ok"><Icon name="check" size={30} /></div>
                <div className="rec-title">¡Correo verificado!</div>
                <div className="rec-text">Tu dirección quedó confirmada. Ya puedes usar todas las funciones de ServiYa.</div>
                <button className="btn btn-primary btn-full btn-lg" onClick={() => navigate('/login')}>Iniciar sesión</button>
            </div>
        );
    }

    if (status === 'invalid') {
        return shell(
            <div className="rec-card">
                <div className="rec-ico" style={{ background: 'var(--c-danger-bg)', color: 'var(--c-danger)' }}><Icon name="xCircle" size={30} /></div>
                <div className="rec-title">Enlace inválido o expirado</div>
                <div className="rec-text">Este enlace de verificación no es válido, ya se usó o venció. Solicita uno nuevo desde tu cuenta.</div>
                <button className="btn btn-primary btn-full btn-lg" onClick={handleResend} disabled={resending}>
                    <Icon name="mail" size={17} />{resending ? 'Enviando…' : 'Reenviar enlace de verificación'}
                </button>
            </div>
        );
    }

    // status === 'prompt' (sin token)
    return shell(
        <div className="rec-card">
            <div className="rec-ico"><Icon name="mail" size={30} /></div>
            <div className="rec-title">Verifica tu correo</div>
            <div className="rec-text">Para crear servicios, enviar solicitudes y adquirir roles necesitas confirmar tu dirección de correo. Revisa tu bandeja o reenvía el enlace.</div>
            <button className="btn btn-primary btn-full btn-lg" onClick={handleResend} disabled={resending}>
                <Icon name="mail" size={17} />{resending ? 'Enviando…' : 'Reenviar enlace de verificación'}
            </button>
            <p className="rec-foot">¿Ya lo verificaste? <Link to="/login">Inicia sesión</Link></p>
        </div>
    );
}

export default VerifyEmailPage;
