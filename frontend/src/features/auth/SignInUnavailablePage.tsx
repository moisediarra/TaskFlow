import { Button } from '@/components/ui/button'
import { Logo } from '@/components/common/Logo'

/** Shown when the sign-in service cannot be reached, instead of a redirect that would not work. */
export function SignInUnavailablePage() {
  return (
    <div className="grid min-h-svh place-items-center p-6">
      <div className="max-w-sm text-center">
        <Logo className="mx-auto" />
        <h1 className="mt-6 text-xl font-semibold tracking-tight">Sign-in is unavailable</h1>
        <p className="mt-2 text-sm text-muted-foreground">
          TaskFlow can't reach the sign-in service right now. Please try again in a moment, or contact your IT
          Manager if this continues.
        </p>
        <Button className="mt-6" onClick={() => window.location.reload()}>
          Try again
        </Button>
      </div>
    </div>
  )
}
